/// 轮次日程：按申请查看轮次时间/状态与 AI 前情提要（只读 + 生成提纲）
/// 轮次的创建/编辑/取消在 Web 端
import 'package:flutter/material.dart';
import 'package:provider/provider.dart';

import '../core/api.dart';
import '../core/career_ui.dart';
import '../state/app_state.dart';

/// 轮次类型标签（roundType 为开放字符串，未知值原样展示）
const Map<String, String> kRoundTypeLabels = {
  'WRITTEN': '笔试',
  'TECH1': '技术一面',
  'TECH2': '技术二面',
  'CROSS': '交叉面',
  'HR': 'HR面',
  'FINAL': '终面',
};

class RoundsPage extends StatefulWidget {
  const RoundsPage({super.key, this.applicationId, this.applicationTitle});

  /// 从管道页带入则默认选中该申请；从首页宫格进入为 null（自动选第一个申请）
  final String? applicationId;
  final String? applicationTitle;

  @override
  State<RoundsPage> createState() => _RoundsPageState();
}

class _RoundsPageState extends State<RoundsPage> {
  List<Map<String, dynamic>> _apps = [];
  String? _selectedAppId;
  Map<String, String> _companyNames = {};
  Map<String, String> _positionTitles = {};
  List<Map<String, dynamic>> _rounds = [];
  bool _loadingApps = true;
  bool _loadingRounds = false;
  String? _error;
  String? _generatingRoundId;

  @override
  void initState() {
    super.initState();
    _selectedAppId = widget.applicationId;
    _loadApps();
  }

  Future<void> _loadApps() async {
    setState(() {
      _loadingApps = true;
      _error = null;
    });
    final api = context.read<AuthState>().api;
    try {
      final results = await Future.wait([
        api.get('/api/v2/career/applications'),
        api.get('/api/v2/career/companies'),
        api.get('/api/v2/career/positions'),
      ]);
      _apps = (results[0] as List)
          .map((e) => Map<String, dynamic>.from(e as Map))
          .toList();
      _companyNames = nameMapOf(results[1] as List, 'name');
      _positionTitles = nameMapOf(results[2] as List, 'title');
      _error = null;
    } on ApiException catch (e) {
      _error = e.message;
    } catch (e) {
      _error = '加载申请失败：$e';
    }
    if (!mounted) return;
    // 管道页带入的申请可能已被删除：不在列表时回退到第一个申请，避免下拉 value 断言
    if (_selectedAppId != null &&
        !_apps.any((a) => '${a['id']}' == _selectedAppId)) {
      _selectedAppId = null;
    }
    setState(() => _loadingApps = false);
    if (_selectedAppId != null) {
      await _loadRounds();
    } else if (_apps.isNotEmpty) {
      await _selectApp('${_apps.first['id']}');
    }
  }

  Future<void> _selectApp(String appId) async {
    setState(() {
      _selectedAppId = appId;
      _loadingRounds = true;
      _error = null;
    });
    await _loadRounds();
  }

  Future<void> _loadRounds() async {
    final appId = _selectedAppId;
    if (appId == null) return;
    setState(() {
      _loadingRounds = true;
      _error = null;
    });
    final api = context.read<AuthState>().api;
    try {
      final data = await api.get('/api/v2/career/applications/$appId/rounds');
      _rounds = (data as List)
          .map((e) => Map<String, dynamic>.from(e as Map))
          .toList();
      // 接口不保证顺序：按 scheduledAt 升序，无日程的轮次排到最后
      _rounds.sort((a, b) {
        final x = parseInstant(a['scheduledAt']);
        final y = parseInstant(b['scheduledAt']);
        if (x == null && y == null) return 0;
        if (x == null) return 1;
        if (y == null) return -1;
        return x.compareTo(y);
      });
      _error = null;
    } on ApiException catch (e) {
      _error = e.message;
    } catch (e) {
      _error = '加载轮次失败：$e';
    }
    if (!mounted) return;
    setState(() => _loadingRounds = false);
  }

  String _appTitle(Map<String, dynamic> app) {
    final company = _companyNames['${app['companyId'] ?? ''}'] ?? '未知公司';
    final title = _positionTitles['${app['positionId'] ?? ''}'] ?? '未知职位';
    return '$title · $company';
  }

  /// 生成前情提要：POST /rounds/{roundId}/briefing?applicationId=xxx（合同：applicationId 为 query param）
  /// 响应 {generated, briefing, error}；generated=false 展示 error 文案（AI 失败可重试，不抛 5xx）
  Future<void> _generateBriefing(Map<String, dynamic> round) async {
    final roundId = '${round['id']}';
    final appId = _selectedAppId!;
    // 异步间隙前先把上下文对象取好，避免跨 await 使用 BuildContext
    final messenger = ScaffoldMessenger.of(context);
    final api = context.read<AuthState>().api;
    setState(() => _generatingRoundId = roundId);
    try {
      final data = await api
          .post('/api/v2/career/rounds/$roundId/briefing?applicationId=$appId');
      final generated = data is Map && data['generated'] == true;
      final error = data is Map ? data['error'] : null;
      messenger.showSnackBar(SnackBar(
        content: Text(
            generated ? '提纲已生成' : '${error ?? 'AI 服务暂不可用，可稍后重试'}'),
      ));
    } on ApiException catch (e) {
      messenger.showSnackBar(SnackBar(content: Text(e.message)));
    } catch (e) {
      messenger.showSnackBar(SnackBar(content: Text('生成失败：$e')));
    }
    if (!mounted) return;
    setState(() => _generatingRoundId = null);
    _loadRounds();
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(
        title: Text(
          widget.applicationTitle ?? '轮次日程',
          style: const TextStyle(fontSize: 17),
        ),
        backgroundColor: Colors.white,
      ),
      body: _loadingApps
          ? const Center(child: CircularProgressIndicator())
          : _error != null && _apps.isEmpty
              ? Center(
                  child: Column(
                    mainAxisSize: MainAxisSize.min,
                    children: [
                      Text(_error!, style: const TextStyle(color: Colors.red)),
                      const SizedBox(height: 12),
                      TextButton(onPressed: _loadApps, child: const Text('重试')),
                    ],
                  ),
                )
              : _apps.isEmpty
                  ? const Center(
                      child: Text('还没有求职申请\n先在 Web 端创建申请并安排轮次日程',
                          textAlign: TextAlign.center,
                          style:
                              TextStyle(color: Colors.black45, height: 1.6)),
                    )
                  : Column(
                      children: [
                        Container(
                          color: Colors.white,
                          padding: const EdgeInsets.symmetric(
                              horizontal: 12, vertical: 8),
                          child: DropdownButtonFormField<String>(
                            value: _selectedAppId,
                            isExpanded: true,
                            decoration: const InputDecoration(
                              labelText: '选择申请',
                              border: OutlineInputBorder(),
                              isDense: true,
                            ),
                            items: [
                              for (final app in _apps)
                                DropdownMenuItem(
                                  value: '${app['id']}',
                                  child: Text(_appTitle(app),
                                      maxLines: 1,
                                      overflow: TextOverflow.ellipsis,
                                      style: const TextStyle(fontSize: 13)),
                                ),
                            ],
                            onChanged: (v) {
                              if (v != null && v != _selectedAppId) {
                                _selectApp(v);
                              }
                            },
                          ),
                        ),
                        const Divider(height: 1),
                        Expanded(
                          child: _selectedAppId == null || _loadingRounds
                              ? const Center(
                                  child: CircularProgressIndicator())
                              : _error != null
                                  ? Center(
                                      child: Column(
                                        mainAxisSize: MainAxisSize.min,
                                        children: [
                                          Text(_error!,
                                              style: const TextStyle(
                                                  color: Colors.red)),
                                          const SizedBox(height: 12),
                                          TextButton(
                                              onPressed: _loadRounds,
                                              child: const Text('重试')),
                                        ],
                                      ),
                                    )
                                  : _rounds.isEmpty
                                      ? const Center(
                                          child: Text(
                                              '该申请还没有轮次\n在 Web 端「轮次准备」页安排轮次日程',
                                              textAlign: TextAlign.center,
                                              style: TextStyle(
                                                  color: Colors.black45,
                                                  height: 1.6)),
                                        )
                                      : RefreshIndicator(
                                          onRefresh: _loadRounds,
                                          child: ListView.separated(
                                            padding: const EdgeInsets.all(12),
                                            itemCount: _rounds.length,
                                            separatorBuilder: (_, __) =>
                                                const SizedBox(height: 8),
                                            itemBuilder: (context, i) {
                                              final round = _rounds[i];
                                              return _RoundCard(
                                                round: round,
                                                generating: _generatingRoundId ==
                                                    '${round['id']}',
                                                onGenerate: () =>
                                                    _generateBriefing(round),
                                              );
                                            },
                                          ),
                                        ),
                        ),
                      ],
                    ),
    );
  }
}

/// 单个轮次卡片：日程信息 + 前情提要（briefing 宽容渲染）+ 生成按钮
class _RoundCard extends StatelessWidget {
  const _RoundCard({
    required this.round,
    required this.generating,
    required this.onGenerate,
  });

  final Map<String, dynamic> round;
  final bool generating;
  final VoidCallback onGenerate;

  @override
  Widget build(BuildContext context) {
    final status = '${round['status'] ?? ''}';
    final roundType = '${round['roundType'] ?? ''}';
    final briefing = round['briefing'];
    final location = '${round['locationOrLink'] ?? ''}';
    final notes = '${round['notes'] ?? ''}';
    return Card(
      margin: EdgeInsets.zero,
      child: Padding(
        padding: const EdgeInsets.all(14),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(
              children: [
                Expanded(
                  child: Text(kRoundTypeLabels[roundType] ?? roundType,
                      style: const TextStyle(
                          fontSize: 14, fontWeight: FontWeight.w600)),
                ),
                StatusBadge(
                  label: kRoundStatusLabels[status] ?? status,
                  color: status == 'PLANNED'
                      ? Colors.orange
                      : status == 'COMPLETED'
                          ? Colors.green
                          : Colors.blueGrey,
                ),
              ],
            ),
            const SizedBox(height: 6),
            Text('时间 ${instantText(round['scheduledAt'])}',
                style: const TextStyle(
                    fontSize: 12.5, color: Colors.black54)),
            if (location.isNotEmpty && location != 'null')
              Padding(
                padding: const EdgeInsets.only(top: 2),
                child: Text('地点/链接 $location',
                    style: const TextStyle(
                        fontSize: 12.5, color: Colors.black54)),
              ),
            if (notes.isNotEmpty && notes != 'null')
              Padding(
                padding: const EdgeInsets.only(top: 2),
                child: Text('备注 $notes',
                    style: const TextStyle(
                        fontSize: 12.5, color: Colors.black54)),
              ),
            const Divider(height: 20),
            if (briefing == null)
              const Text('暂无前情提要，可让 AI 结合 JD 分析、简历与公司信息生成',
                  style: TextStyle(fontSize: 12, color: Colors.black38))
            else
              Container(
                width: double.infinity,
                padding: const EdgeInsets.all(10),
                decoration: BoxDecoration(
                  color: const Color(0xFFF7F8FC),
                  borderRadius: BorderRadius.circular(8),
                ),
                child: JsonBlock(data: briefing),
              ),
            if (status != 'CANCELLED')
              Align(
                alignment: Alignment.centerRight,
                child: TextButton.icon(
                  onPressed: generating ? null : onGenerate,
                  icon: generating
                      ? const SizedBox(
                          width: 14,
                          height: 14,
                          child: CircularProgressIndicator(strokeWidth: 2))
                      : const Icon(Icons.auto_awesome, size: 16),
                  label: Text(briefing == null ? '生成提纲' : '重新生成',
                      style: const TextStyle(fontSize: 12)),
                ),
              ),
          ],
        ),
      ),
    );
  }
}
