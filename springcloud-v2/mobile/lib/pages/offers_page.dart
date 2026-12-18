/// Offer 列表：聚合查看全部申请已录入的 Offer + 多选 AI 对比（结果即时返回不落库）
/// Offer 的录入/编辑/状态流转（含接受）在 Web 端
import 'package:flutter/material.dart';
import 'package:provider/provider.dart';

import '../core/api.dart';
import '../core/career_ui.dart';
import '../state/app_state.dart';

/// Offer 状态展示色（RECEIVED/ACCEPTED/DECLINED/EXPIRED）
/// 分组卡片与单条 Offer 行共用，故放在文件级而非 State 内
Color _offerStatusColor(String status) {
  switch (status) {
    case 'ACCEPTED':
      return Colors.green;
    case 'DECLINED':
      return Colors.grey;
    case 'EXPIRED':
      return Colors.red;
    default:
      return Colors.purple; // RECEIVED
  }
}

class OffersPage extends StatefulWidget {
  const OffersPage({super.key});

  @override
  State<OffersPage> createState() => _OffersPageState();
}

class _OffersPageState extends State<OffersPage> {
  /// 分组数据：[{application: Map, offers: List<Map>}]
  List<Map<String, dynamic>> _groups = [];
  final Set<String> _selectedOfferIds = {};
  Map<String, String> _companyNames = {};
  Map<String, String> _positionTitles = {};
  bool _loading = true;
  bool _comparing = false;
  String? _error;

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
      final results = await Future.wait([
        api.get('/api/v2/career/applications'),
        api.get('/api/v2/career/companies'),
        api.get('/api/v2/career/positions'),
      ]);
      _companyNames = nameMapOf(results[1] as List, 'name');
      _positionTitles = nameMapOf(results[2] as List, 'title');
      final apps = (results[0] as List)
          .map((e) => Map<String, dynamic>.from(e as Map))
          .toList();
      // 逐申请拉 Offer（无全局列表端点）；单个申请拉取失败静默跳过
      final offerLists = await Future.wait(apps.map((app) async {
        try {
          final offers =
              await api.get('/api/v2/career/applications/${app['id']}/offers');
          return (offers as List)
              .map((e) => Map<String, dynamic>.from(e as Map))
              .toList();
        } catch (_) {
          return <Map<String, dynamic>>[];
        }
      }));
      final groups = <Map<String, dynamic>>[];
      for (var i = 0; i < apps.length; i++) {
        if (offerLists[i].isNotEmpty) {
          groups.add({'application': apps[i], 'offers': offerLists[i]});
        }
      }
      // 组内 Offer：接口不保证顺序，按 receivedAt 倒序（最新收到的在前），无时间排最后
      for (final g in groups) {
        final offers = g['offers'] as List;
        offers.sort((a, b) {
          final x = parseInstant((a as Map)['receivedAt']);
          final y = parseInstant(b['receivedAt']);
          if (x == null && y == null) return 0;
          if (x == null) return 1;
          if (y == null) return -1;
          return y.compareTo(x);
        });
      }
      // 分组之间：按该组最新 Offer 的 receivedAt 倒序，无 Offer 时间的组排最后
      groups.sort((a, b) {
        final x = parseInstant((a['offers'] as List).first['receivedAt']);
        final y = parseInstant((b['offers'] as List).first['receivedAt']);
        if (x == null && y == null) return 0;
        if (x == null) return 1;
        if (y == null) return -1;
        return y.compareTo(x);
      });
      _groups = groups;
      _selectedOfferIds.clear();
      _error = null;
    } on ApiException catch (e) {
      _error = e.message;
    } catch (e) {
      _error = '加载失败：$e';
    }
    if (!mounted) return;
    setState(() => _loading = false);
  }

  String _groupTitle(Map<String, dynamic> app) {
    final company = _companyNames['${app['companyId'] ?? ''}'] ?? '未知公司';
    final title = _positionTitles['${app['positionId'] ?? ''}'] ?? '未知职位';
    return '$title · $company';
  }

  void _toggleSelect(String offerId) {
    setState(() {
      if (_selectedOfferIds.contains(offerId)) {
        _selectedOfferIds.remove(offerId);
      } else {
        _selectedOfferIds.add(offerId);
      }
    });
  }

  /// AI 对比（扣 offerCompare 配额）：POST /offers/compare {offerIds}
  /// 响应 {generated, analysis, error}；analysis 为 AI 对比 JSON（量化对比/维度评分/风险提示/建议倾向），宽容渲染
  Future<void> _compare() async {
    if (_selectedOfferIds.length < 2) return;
    // 异步间隙前先取好 messenger/api，await 之后不再跨上下文使用 BuildContext
    final messenger = ScaffoldMessenger.of(context);
    final api = context.read<AuthState>().api;
    setState(() => _comparing = true);
    try {
      final data = await api.post('/api/v2/career/offers/compare',
          body: {'offerIds': _selectedOfferIds.toList()});
      final generated = data is Map && data['generated'] == true;
      final analysis = data is Map ? data['analysis'] : null;
      final errorText = data is Map
          ? '${data['error'] ?? 'AI 服务暂不可用，可稍后重试'}'
          : 'AI 服务暂不可用，可稍后重试';
      if (!mounted) return;
      await showModalBottomSheet<void>(
        context: context,
        isScrollControlled: true,
        builder: (ctx) => SafeArea(
          child: Container(
            constraints: BoxConstraints(
                maxHeight: MediaQuery.of(ctx).size.height * 0.75),
            padding: const EdgeInsets.all(20),
            child: Column(
              mainAxisSize: MainAxisSize.min,
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text('Offer 对比结果',
                    style: Theme.of(ctx).textTheme.titleMedium),
                const SizedBox(height: 12),
                Flexible(
                  child: SingleChildScrollView(
                    child: generated && analysis != null
                        ? JsonBlock(data: analysis)
                        : Text(errorText,
                            style: const TextStyle(
                                fontSize: 13, color: Colors.black54)),
                  ),
                ),
                SizedBox(
                  width: double.infinity,
                  child: TextButton(
                    onPressed: () => Navigator.pop(ctx),
                    child: const Text('关闭'),
                  ),
                ),
              ],
            ),
          ),
        ),
      );
    } on ApiException catch (e) {
      // 统一展示后端 message（402 offerCompare 配额不足时即配额文案，见 ApiException.isQuota）
      messenger.showSnackBar(SnackBar(content: Text(e.message)));
    } catch (e) {
      messenger.showSnackBar(SnackBar(content: Text('对比失败：$e')));
    }
    if (!mounted) return;
    setState(() => _comparing = false);
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(
        title: const Text('Offer 列表', style: TextStyle(fontSize: 17)),
        backgroundColor: Colors.white,
      ),
      bottomNavigationBar: SafeArea(
        child: Container(
          padding: const EdgeInsets.fromLTRB(16, 8, 16, 8),
          decoration: BoxDecoration(
            color: Colors.white,
            border: Border(top: BorderSide(color: Colors.grey.shade200)),
          ),
          child: FilledButton.icon(
            onPressed: (_selectedOfferIds.length >= 2 && !_comparing)
                ? _compare
                : null,
            style: FilledButton.styleFrom(
              backgroundColor: Theme.of(context).primaryColor,
            ),
            icon: _comparing
                ? const SizedBox(
                    width: 16,
                    height: 16,
                    child: CircularProgressIndicator(
                        strokeWidth: 2, color: Colors.white))
                : const Icon(Icons.insights),
            label: Text(
              _comparing
                  ? 'AI 对比中…'
                  : 'AI 对比（已选 ${_selectedOfferIds.length} 个，需 ≥2）',
            ),
          ),
        ),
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
              : _groups.isEmpty
                  ? const Center(
                      child: Text('还没有已录入的 Offer\n在 Web 端申请进入 OFFER 状态后录入',
                          textAlign: TextAlign.center,
                          style:
                              TextStyle(color: Colors.black45, height: 1.6)),
                    )
                  : RefreshIndicator(
                      onRefresh: _load,
                      child: ListView.separated(
                        padding: const EdgeInsets.all(12),
                        itemCount: _groups.length,
                        separatorBuilder: (_, __) => const SizedBox(height: 8),
                        itemBuilder: (context, i) {
                          final g = _groups[i];
                          final app =
                              Map<String, dynamic>.from(g['application'] as Map);
                          final offers = (g['offers'] as List)
                              .map((e) =>
                                  Map<String, dynamic>.from(e as Map))
                              .toList();
                          return Card(
                            margin: EdgeInsets.zero,
                            child: Column(
                              crossAxisAlignment: CrossAxisAlignment.start,
                              children: [
                                Padding(
                                  padding:
                                      const EdgeInsets.fromLTRB(16, 12, 16, 4),
                                  child: Row(
                                    children: [
                                      Expanded(
                                        child: Text(_groupTitle(app),
                                            maxLines: 1,
                                            overflow: TextOverflow.ellipsis,
                                            style: const TextStyle(
                                                fontSize: 13.5,
                                                fontWeight: FontWeight.w600)),
                                      ),
                                      Text('${offers.length} 个 Offer',
                                          style: const TextStyle(
                                              fontSize: 12,
                                              color: Colors.black45)),
                                    ],
                                  ),
                                ),
                                const Divider(height: 8),
                                for (final offer in offers)
                                  _OfferTile(
                                    offer: offer,
                                    selected: _selectedOfferIds
                                        .contains('${offer['id']}'),
                                    onToggle: () => _toggleSelect(
                                        '${offer['id']}'),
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

/// 单个 Offer 行：勾选参与对比 + 关键字段只读展示
class _OfferTile extends StatelessWidget {
  const _OfferTile({
    required this.offer,
    required this.selected,
    required this.onToggle,
  });

  final Map<String, dynamic> offer;
  final bool selected;
  final VoidCallback onToggle;

  @override
  Widget build(BuildContext context) {
    final status = '${offer['status'] ?? ''}';
    final base = '${offer['baseSalary'] ?? '-'}';
    final bonus = '${offer['bonus'] ?? ''}';
    final equity = '${offer['equity'] ?? ''}';
    final location = '${offer['location'] ?? '-'}';
    return CheckboxListTile(
      value: selected,
      onChanged: (_) => onToggle(),
      controlAffinity: ListTileControlAffinity.leading,
      dense: true,
      title: Text('$base · $location',
          maxLines: 1,
          overflow: TextOverflow.ellipsis,
          style: TextStyle(
              fontSize: 13.5,
              fontWeight: selected ? FontWeight.w600 : FontWeight.normal)),
      subtitle: Padding(
        padding: const EdgeInsets.only(top: 3),
        child: Text(
          '奖金 ${bonus.isEmpty || bonus == 'null' ? '-' : bonus}'
          ' · 期权 ${equity.isEmpty || equity == 'null' ? '-' : equity}'
          ' · 截止 ${instantText(offer['deadlineAt'])}',
          maxLines: 2,
          overflow: TextOverflow.ellipsis,
          style: const TextStyle(fontSize: 11.5),
        ),
      ),
      secondary: StatusBadge(
        label: kOfferStatusLabels[status] ?? status,
        color: _offerStatusColor(status),
      ),
    );
  }
}
