/// 求职管道：申请列表（状态徽章、只读详情、合法状态流转）+ 轮次日程入口
/// 完整编辑（建公司/职位/简历/申请、备注维护）在 Web 端
import 'package:flutter/material.dart';
import 'package:provider/provider.dart';

import '../core/api.dart';
import '../core/career_ui.dart';
import '../state/app_state.dart';
import 'rounds_page.dart';

/// 申请状态合法流转表（对照 career-service ApplicationStatus.canTransitionTo：
/// 主链 WISHLIST→APPLIED→INTERVIEWING→OFFER→ACCEPTED 允许按序跳步；
/// 非终态均可进入 REJECTED/CLOSED；终态不可再流转）
const Map<String, List<String>> kApplicationTransitions = {
  'WISHLIST': [
    'APPLIED',
    'INTERVIEWING',
    'OFFER',
    'ACCEPTED',
    'REJECTED',
    'CLOSED'
  ],
  'APPLIED': ['INTERVIEWING', 'OFFER', 'ACCEPTED', 'REJECTED', 'CLOSED'],
  'INTERVIEWING': ['OFFER', 'ACCEPTED', 'REJECTED', 'CLOSED'],
  'OFFER': ['ACCEPTED', 'REJECTED', 'CLOSED'],
  'ACCEPTED': [],
  'REJECTED': [],
  'CLOSED': [],
};

class PipelinePage extends StatefulWidget {
  const PipelinePage({super.key});

  @override
  State<PipelinePage> createState() => _PipelinePageState();
}

class _PipelinePageState extends State<PipelinePage> {
  List<Map<String, dynamic>> _apps = [];
  Map<String, String> _companyNames = {};
  Map<String, String> _positionTitles = {};
  bool _loading = true;
  String? _error;
  String? _transitioningId;

  @override
  void initState() {
    super.initState();
    _load();
  }

  Future<void> _load() async {
    setState(() {
      _loading = true;
      _error = null;
    });
    final api = context.read<AuthState>().api;
    try {
      // 申请列表 + 公司/职位字典并行拉取（ApplicationView 只含 id，展示需名称）
      final results = await Future.wait([
        api.get('/api/v2/career/applications'),
        api.get('/api/v2/career/companies'),
        api.get('/api/v2/career/positions'),
      ]);
      _apps =
          (results[0] as List).map((e) => Map<String, dynamic>.from(e as Map)).toList();
      _companyNames = nameMapOf(results[1] as List, 'name');
      _positionTitles = nameMapOf(results[2] as List, 'title');
      _error = null;
    } on ApiException catch (e) {
      _error = e.message;
    } catch (e) {
      _error = '加载失败：$e';
    }
    if (!mounted) return;
    setState(() => _loading = false);
  }

  String _appTitle(Map<String, dynamic> app) {
    final positionId = '${app['positionId'] ?? ''}';
    final companyId = '${app['companyId'] ?? ''}';
    final title = _positionTitles[positionId] ?? '未知职位';
    final company = _companyNames[companyId] ?? '未知公司';
    return '$title · $company';
  }

  Future<void> _transition(Map<String, dynamic> app, String target) async {
    final id = '${app['id']}';
    final label = kApplicationStatusLabels[target] ?? target;
    // 异步间隙前先把上下文对象取好，避免跨 await 使用 BuildContext
    final messenger = ScaffoldMessenger.of(context);
    final api = context.read<AuthState>().api;
    final ok = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: Text('流转到「$label」？'),
        content: const Text('状态流转由后端状态机校验；进入已接受/已拒绝/已关闭终态后不可再变更。'),
        actions: [
          TextButton(
              onPressed: () => Navigator.pop(ctx, false),
              child: const Text('取消')),
          FilledButton(
              onPressed: () => Navigator.pop(ctx, true), child: const Text('确认')),
        ],
      ),
    );
    if (ok != true || !mounted) return;
    setState(() => _transitioningId = id);
    try {
      await api.patch('/api/v2/career/applications/$id', body: {'status': target});
      messenger.showSnackBar(SnackBar(content: Text('已流转到「$label」')));
    } on ApiException catch (e) {
      // 409 非法流转 / 402 配额等直接展示后端 message
      messenger.showSnackBar(SnackBar(content: Text(e.message)));
    } catch (e) {
      messenger.showSnackBar(SnackBar(content: Text('操作失败：$e')));
    }
    if (!mounted) return;
    setState(() => _transitioningId = null);
    _load();
  }

  void _openDetail(Map<String, dynamic> app) {
    showModalBottomSheet<void>(
      context: context,
      builder: (ctx) => _AppDetailSheet(
        app: app,
        companyName: _companyNames['${app['companyId'] ?? ''}'] ?? '-',
        positionTitle: _positionTitles['${app['positionId'] ?? ''}'] ?? '-',
      ),
    );
  }

  void _openRounds(Map<String, dynamic> app) {
    Navigator.of(context).push(MaterialPageRoute(
      builder: (_) => RoundsPage(
        applicationId: '${app['id']}',
        applicationTitle: _appTitle(app),
      ),
    ));
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(
        title: const Text('求职管道', style: TextStyle(fontSize: 17)),
        backgroundColor: Colors.white,
      ),
      body: _loading
          ? const Center(child: CircularProgressIndicator())
          : _error != null
              ? Center(
                  child: Column(
                    mainAxisSize: MainAxisSize.min,
                    children: [
                      Text(_error!, style: const TextStyle(color: Colors.red)),
                      const SizedBox(height: 12),
                      TextButton(onPressed: _load, child: const Text('重试')),
                    ],
                  ),
                )
              : _apps.isEmpty
                  ? const Center(
                      child: Text(
                        '还没有求职申请\n先到 Web 端「求职管道」创建公司与职位吧',
                        textAlign: TextAlign.center,
                        style: TextStyle(color: Colors.black45, height: 1.6),
                      ),
                    )
                  : RefreshIndicator(
                      onRefresh: _load,
                      child: ListView.separated(
                        padding: const EdgeInsets.all(12),
                        itemCount: _apps.length,
                        separatorBuilder: (_, __) => const SizedBox(height: 8),
                        itemBuilder: (context, i) {
                          final app = _apps[i];
                          final status = '${app['status'] ?? ''}';
                          final targets =
                              kApplicationTransitions[status] ?? const [];
                          return Card(
                            margin: EdgeInsets.zero,
                            child: Column(
                              crossAxisAlignment: CrossAxisAlignment.start,
                              children: [
                                ListTile(
                                  onTap: () => _openDetail(app),
                                  title: Text(_appTitle(app),
                                      maxLines: 1,
                                      overflow: TextOverflow.ellipsis,
                                      style: const TextStyle(fontSize: 14)),
                                  subtitle: Text(
                                    '投递 ${instantText(app['appliedAt'])} · '
                                    '更新 ${instantText(app['updatedAt'])}',
                                    style: const TextStyle(fontSize: 11.5),
                                  ),
                                  trailing: StatusBadge(
                                    label: kApplicationStatusLabels[status] ??
                                        status,
                                    color: applicationStatusColor(status),
                                  ),
                                ),
                                Padding(
                                  padding: const EdgeInsets.fromLTRB(16, 0, 16, 12),
                                  child: Wrap(
                                    spacing: 8,
                                    runSpacing: 4,
                                    children: [
                                      if (_transitioningId == '${app['id']}')
                                        const SizedBox(
                                          width: 16,
                                          height: 16,
                                          child: CircularProgressIndicator(
                                              strokeWidth: 2),
                                        ),
                                      TextButton.icon(
                                        onPressed: () => _openRounds(app),
                                        icon: const Icon(Icons.event_note, size: 16),
                                        label: const Text('轮次日程',
                                            style: TextStyle(fontSize: 12)),
                                      ),
                                      for (final t in targets)
                                        ActionChip(
                                          backgroundColor:
                                              (t == 'REJECTED' || t == 'CLOSED')
                                                  ? Colors.red.shade50
                                                  : null,
                                          label: Text(
                                            kApplicationStatusLabels[t] ?? t,
                                            style: TextStyle(
                                              fontSize: 12,
                                              color: (t == 'REJECTED' ||
                                                      t == 'CLOSED')
                                                  ? Colors.red
                                                  : Theme.of(context).primaryColor,
                                            ),
                                          ),
                                          onPressed: () => _transition(app, t),
                                        ),
                                    ],
                                  ),
                                ),
                              ],
                            ),
                          );
                        },
                      ),
                    ),
    );
  }
}

/// 只读详情（完整编辑在 Web 端）
class _AppDetailSheet extends StatelessWidget {
  const _AppDetailSheet({
    required this.app,
    required this.companyName,
    required this.positionTitle,
  });

  final Map<String, dynamic> app;
  final String companyName;
  final String positionTitle;

  Widget _row(String label, String value) {
    return Padding(
      padding: const EdgeInsets.only(bottom: 10),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          SizedBox(
            width: 88,
            child: Text(label,
                style: const TextStyle(fontSize: 13, color: Colors.black45)),
          ),
          Expanded(
            child: Text(value, style: const TextStyle(fontSize: 13, height: 1.4)),
          ),
        ],
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    final status = '${app['status'] ?? ''}';
    return SafeArea(
      child: Container(
        padding: const EdgeInsets.all(20),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(
              children: [
                Expanded(
                  child: Text('$positionTitle · $companyName',
                      maxLines: 2,
                      overflow: TextOverflow.ellipsis,
                      style: const TextStyle(
                          fontSize: 16, fontWeight: FontWeight.w600)),
                ),
                StatusBadge(
                  label: kApplicationStatusLabels[status] ?? status,
                  color: applicationStatusColor(status),
                ),
              ],
            ),
            const SizedBox(height: 16),
            Flexible(
              child: SingleChildScrollView(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    _row('期望薪资', '${app['expectedSalary'] ?? '-'}'),
                    _row('备注', '${app['notes'] ?? '-'}'),
                    _row('投递时间', instantText(app['appliedAt'])),
                    _row('更新时间', instantText(app['updatedAt'])),
                    _row('简历ID', '${app['resumeId'] ?? '-'}'),
                  ],
                ),
              ),
            ),
            const SizedBox(height: 8),
            SizedBox(
              width: double.infinity,
              child: TextButton(
                onPressed: () => Navigator.pop(context),
                child: const Text('关闭'),
              ),
            ),
          ],
        ),
      ),
    );
  }
}
