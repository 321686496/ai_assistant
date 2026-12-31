/// 我的：账号信息 / 配额 / 会员方案（支付预留）/ 退出登录
import 'dart:convert';

import 'package:flutter/material.dart';
import 'package:provider/provider.dart';
import 'package:url_launcher/url_launcher.dart';

import '../core/api.dart';
import '../state/app_state.dart';

class AccountTab extends StatefulWidget {
  const AccountTab({super.key});

  @override
  State<AccountTab> createState() => _AccountTabState();
}

class _AccountTabState extends State<AccountTab> {
  List<Map<String, dynamic>>? _plans;
  List<Map<String, dynamic>>? _orders;
  List<Map<String, dynamic>>? _logs;
  String _recordsError = '';

  @override
  void initState() {
    super.initState();
    _loadPlans();
    _loadRecords();
    WidgetsBinding.instance.addPostFrameCallback((_) {
      context.read<AuthState>().refresh();
    });
  }

  /// 订单与权益流水：接口均按当前登录用户返回，字段兼容 camelCase / snake_case。
  Future<void> _loadRecords() async {
    final api = context.read<AuthState>().api;
    try {
      final results = await Future.wait([
        api.get('/api/v2/payments/orders'),
        api.get('/api/v2/users/usage-logs?limit=50'),
      ]);
      _orders = _toMapList(results[0]);
      _logs = _toMapList(results[1]);
      _recordsError = '';
    } catch (e) {
      _orders ??= <Map<String, dynamic>>[];
      _logs ??= <Map<String, dynamic>>[];
      _recordsError = e is ApiException ? e.message : '加载失败，请稍后重试';
    }
    if (mounted) setState(() {});
  }

  static List<Map<String, dynamic>> _toMapList(dynamic raw) {
    if (raw is! List) return <Map<String, dynamic>>[];
    return raw
        .whereType<Map>()
        .map((e) => Map<String, dynamic>.from(e))
        .toList();
  }

  static dynamic _pick(Map<String, dynamic> m, String camel, String snake,
          [dynamic fallback]) =>
      m[camel] ?? m[snake] ?? fallback;

  static int _asInt(dynamic v) {
    if (v is num) return v.toInt();
    return int.tryParse('${v ?? ''}') ?? 0;
  }

  static String _formatTime(dynamic v) {
    if (v == null) return '—';
    DateTime? t;
    if (v is num) {
      t = DateTime.fromMillisecondsSinceEpoch(
          (v < 100000000000 ? v * 1000 : v).round());
    } else if ('$v'.isNotEmpty) {
      t = DateTime.tryParse('$v');
    }
    if (t == null) return '—';
    String p(int n) => n.toString().padLeft(2, '0');
    return '${t.year}-${p(t.month)}-${p(t.day)} ${p(t.hour)}:${p(t.minute)}';
  }

  static String _statusLabel(String status) {
    switch (status) {
      case 'paid':
        return '已支付';
      case 'pending':
        return '待支付';
      case 'cancelled':
      case 'canceled':
        return '已取消';
      default:
        return status.isEmpty ? '未知状态' : status;
    }
  }

  static Color _statusColor(String status) {
    if (status == 'paid') return Colors.green;
    if (status == 'pending') return Colors.orange;
    if (status == 'cancelled' || status == 'canceled') return Colors.red;
    return Colors.black54;
  }

  static String _kindLabel(String kind) {
    const map = {
      'GRANT': '套餐发放',
      'MIGRATION_GRANT': '权益升级赠送',
      'AI_DEBIT': '权益使用',
      'DEBIT': '权益使用',
      'AI_REFUND': '权益退回',
      'REFUND': '权益退回',
      'ADMIN_ADJUST': '管理员调整',
    };
    return map[kind] ?? (kind.isEmpty ? '权益变动' : kind);
  }

  static String _actionLabel(String key) {
    const map = {
      'resumeParse': '简历解析',
      'offerCompare': 'Offer 对比',
      'onboardingPlan': '入职计划',
      'aiQuestionGen': 'AI 出题',
    };
    return map[key] ?? (key.isEmpty ? 'AI 动作' : key);
  }

  static String _planLabel(String code) {
    const map = {
      'free': '免费版',
      'pro': '专业版',
      'max': '旗舰版',
      'team': '团队版',
      'pro_monthly': '专业版（月付）',
      'pro_yearly': '专业版（年付）',
    };
    return map[code] ?? (code.isEmpty ? '未知方案' : code);
  }

  String _logTitle(Map<String, dynamic> log, Map<String, String> planNames) {
    final kind = '${log['kind'] ?? ''}'.toUpperCase();
    if (kind == 'AI_DEBIT' || kind == 'AI_REFUND') {
      return '${_kindLabel(kind)} · ${_actionLabel('${_pick(log, 'refId', 'ref_id', '')}')}';
    }
    final note = '${log['note'] ?? ''}';
    if (kind == 'GRANT' && note.startsWith('套餐发放：')) {
      final code = note.substring('套餐发放：'.length);
      return '套餐发放：${planNames[code] ?? _planLabel(code)}';
    }
    if (kind == 'MIGRATION_GRANT') return '会员体系升级：赠送简历解析次数';
    return note.isNotEmpty ? note : _kindLabel(kind);
  }

  /// 流水增减：扣减显示负数，发放/退回显示正数，管理员调整保留带符号原值。
  List<Map<String, String>> _logDeltas(Map<String, dynamic> log) {
    final kind = '${log['kind'] ?? ''}'.toUpperCase();
    final refId = '${_pick(log, 'refId', 'ref_id', '')}';
    final minutes = _asInt(log['minutes']);
    final credits = _asInt(log['credits']);
    final resume = _asInt(_pick(log, 'resumeCredits', 'resume_credits', 0));
    int sign(int value) {
      if (value == 0) return 0;
      if (kind == 'ADMIN_ADJUST') return value;
      if (kind == 'DEBIT' || kind == 'AI_DEBIT') return -value.abs();
      if (kind == 'REFUND' ||
          kind == 'AI_REFUND' ||
          kind == 'GRANT' ||
          kind == 'MIGRATION_GRANT') {
        return value.abs();
      }
      return value;
    }

    final result = <Map<String, String>>[];
    void add(String label, int value, String unit) {
      if (value == 0) return;
      result.add({
        'label': label,
        'text': '${value > 0 ? '+' : ''}$value $unit',
        'tone': value > 0 ? 'plus' : 'minus',
      });
    }

    add('面试时长', sign(minutes), '分钟');
    // 旧版简历解析与复盘共用 report_credits，历史流水按当时实际情况展示。
    final legacyResume = (kind == 'AI_DEBIT' || kind == 'AI_REFUND') &&
        refId == 'resumeParse' &&
        resume == 0 &&
        credits != 0;
    if (legacyResume) {
      add('简历解析（旧版共用复盘次数）', sign(credits), '次');
    } else {
      add('复盘次数', sign(credits), '次');
      add('简历解析', sign(resume), '次');
    }
    if (result.isEmpty) {
      result.add({'label': '权益', 'text': '方案调整', 'tone': 'neutral'});
    }
    return result;
  }

  Future<void> _refreshAll() async {
    await Future.wait([
      context.read<AuthState>().refresh(),
      _loadPlans(),
      _loadRecords(),
    ]);
  }

  Future<void> _loadPlans() async {
    final api = context.read<AuthState>().api;
    try {
      final data = await api.get('/api/v2/payments/plans');
      _plans = (data as List)
          .map((e) => _normalizePlan(Map<String, dynamic>.from(e as Map)))
          .toList();
    } catch (_) {
      _plans = [];
    }
    if (mounted) setState(() {});
  }

  /// 新版后端为 camelCase，兼容旧字段；features 可能是 JSON 字符串
  static Map<String, dynamic> _normalizePlan(Map<String, dynamic> p) {
    p['price_cents'] = p['price_cents'] ?? p['priceCents'] ?? 0;
    p['duration_days'] = p['duration_days'] ?? p['durationDays'] ?? 0;
    p['quota_minutes'] = p['quota_minutes'] ?? p['quotaMinutes'] ?? 0;
    p['report_credits'] = p['report_credits'] ?? p['reportCredits'] ?? 0;
    p['resume_parse_credits'] =
        p['resume_parse_credits'] ?? p['resumeParseCredits'] ?? 0;
    final rawFeatures = p['features'] is String
        ? p['features']
        : p['featuresJson'] is String
            ? p['featuresJson']
            : null;
    if (p['features'] is! List && rawFeatures is String) {
      try {
        final decoded = jsonDecode(rawFeatures);
        if (decoded is List) p['features'] = decoded;
      } catch (_) {
        // 忽略无法解析的权益描述
      }
    }
    return p;
  }

  Future<void> _dummyPay(
      dynamic order, ScaffoldMessengerState messenger) async {
    final orderId = '${(order as Map)['id'] ?? order['orderId'] ?? ''}';
    if (orderId.isEmpty) return;
    try {
      await context
          .read<AuthState>()
          .api
          .post('/api/v2/payments/callbacks/dummy', body: {'orderId': orderId});
      messenger.showSnackBar(const SnackBar(content: Text('模拟支付成功，权益已发放')));
    } on ApiException catch (e) {
      messenger.showSnackBar(SnackBar(content: Text(e.message)));
    }
  }

  Future<void> _buy(Map<String, dynamic> plan) async {
    final api = context.read<AuthState>().api;
    try {
      final order = await api
          .post('/api/v2/payments/orders', body: {'planCode': plan['code']});
      if (order is! Map || !mounted) return;
      final payUrl = '${order['pay_url'] ?? order['payUrl'] ?? ''}';
      final amount =
          (((order['amount_cents'] ?? order['amountCents'] ?? 0) as num) / 100)
              .toStringAsFixed(2);
      final messenger = ScaffoldMessenger.of(context);
      await showDialog<void>(
        context: context,
        builder: (ctx) => AlertDialog(
          title: const Text('订单已创建'),
          content: Text('方案：${plan['name']}\n金额：¥$amount\n状态：待支付\n\n'
              '当前为占位支付通道（微信/支付宝接入后自动跳转）。'),
          actions: [
            if (payUrl.startsWith('http'))
              TextButton(
                onPressed: () async {
                  final uri = Uri.parse(payUrl);
                  final ok = await launchUrl(uri,
                      mode: LaunchMode.externalApplication);
                  if (!ok && ctx.mounted) {
                    ScaffoldMessenger.of(context).showSnackBar(
                        const SnackBar(content: Text('无法打开支付链接')));
                  }
                },
                child: const Text('去支付'),
              ),
            if (payUrl.isEmpty)
              TextButton(
                onPressed: () async {
                  Navigator.pop(ctx);
                  await _dummyPay(order, messenger);
                  if (mounted) context.read<AuthState>().refresh();
                },
                child: const Text('模拟支付'),
              ),
            FilledButton(
              onPressed: () {
                Navigator.pop(ctx);
                context.read<AuthState>().refresh();
              },
              child: const Text('我已完成支付，刷新权益'),
            ),
          ],
        ),
      );
    } on ApiException catch (e) {
      if (mounted) {
        ScaffoldMessenger.of(context)
            .showSnackBar(SnackBar(content: Text(e.message)));
      }
    } catch (e) {
      if (mounted) {
        ScaffoldMessenger.of(context)
            .showSnackBar(SnackBar(content: Text('下单失败：$e')));
      }
    }
  }

  Future<void> _logout() async {
    await showDialog<void>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: const Text('退出登录？'),
        actions: [
          TextButton(
              onPressed: () => Navigator.pop(ctx), child: const Text('取消')),
          FilledButton(
            onPressed: () {
              Navigator.pop(ctx);
              context.read<AuthState>().logout();
            },
            child: const Text('退出'),
          ),
        ],
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    final auth = context.watch<AuthState>();
    final user = auth.user;
    final primary = Theme.of(context).primaryColor;
    return Scaffold(
      appBar: AppBar(
          title: const Text('我的', style: TextStyle(fontSize: 17)),
          backgroundColor: Colors.white),
      body: RefreshIndicator(
        onRefresh: _refreshAll,
        child: ListView(
          physics: const AlwaysScrollableScrollPhysics(),
          padding: const EdgeInsets.all(12),
          children: [
            Card(
              child: Padding(
                padding: const EdgeInsets.all(16),
                child: Row(
                  children: [
                    CircleAvatar(
                      radius: 26,
                      backgroundColor: primary.withOpacity(0.12),
                      child: Text(
                        (user?.nickname.isNotEmpty ?? false)
                            ? user!.nickname.characters.first
                            : '?',
                        style: TextStyle(
                            fontSize: 22,
                            color: primary,
                            fontWeight: FontWeight.bold),
                      ),
                    ),
                    const SizedBox(width: 14),
                    Expanded(
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Text(user?.nickname ?? '-',
                              style: const TextStyle(
                                  fontSize: 16, fontWeight: FontWeight.bold)),
                          const SizedBox(height: 2),
                          Text(user?.email ?? '-',
                              style: const TextStyle(
                                  fontSize: 12, color: Colors.black45)),
                        ],
                      ),
                    ),
                    Container(
                      padding: const EdgeInsets.symmetric(
                          horizontal: 10, vertical: 4),
                      decoration: BoxDecoration(
                        color: primary.withOpacity(0.08),
                        borderRadius: BorderRadius.circular(999),
                      ),
                      child: Text(user?.planName ?? '-',
                          style: TextStyle(fontSize: 12, color: primary)),
                    ),
                  ],
                ),
              ),
            ),
            Card(
              child: Padding(
                padding: const EdgeInsets.all(16),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Row(
                      children: [
                        const Text('当前权益',
                            style: TextStyle(
                                fontSize: 15, fontWeight: FontWeight.bold)),
                        const Spacer(),
                        if ((user?.planExpiresAt ?? 0) > 0)
                          Text('${user!.planExpiryText} 到期',
                              style: const TextStyle(
                                  fontSize: 11, color: Colors.black45)),
                      ],
                    ),
                    const SizedBox(height: 12),
                    Row(
                      children: [
                        Expanded(
                          child: _quotaTile(
                              '${user?.quotaMinutes ?? 0}', '剩余面试分钟'),
                        ),
                        Expanded(
                          child: _quotaTile(
                              '${user?.reportCredits ?? 0}', '剩余复盘次数'),
                        ),
                        Expanded(
                          child: _quotaTile(
                              '${user?.resumeParseCredits ?? 0}', '剩余简历解析'),
                        ),
                      ],
                    ),
                    const SizedBox(height: 10),
                    const Text(
                      '面试按分钟扣减；复盘分析、Offer 对比、入职计划、AI 出题消耗复盘次数；上传或重新解析简历消耗简历解析次数，两者互不占用。',
                      style: TextStyle(fontSize: 11.5, color: Colors.black45),
                    ),
                  ],
                ),
              ),
            ),
            // 会员方案
            const Padding(
              padding: EdgeInsets.fromLTRB(4, 8, 4, 8),
              child:
                  Text('会员方案', style: TextStyle(fontWeight: FontWeight.bold)),
            ),
            if (_plans == null)
              const Center(child: CircularProgressIndicator())
            else if (_plans!.isEmpty)
              const Card(
                  child: Padding(
                      padding: EdgeInsets.all(16),
                      child: Text('暂无可购方案', style: TextStyle(fontSize: 13))))
            else
              ..._plans!.map((p) {
                final features = (p['features'] as List?) ?? const [];
                final price = (((p['price_cents'] as num?) ?? 0) / 100)
                    .toStringAsFixed(0);
                return Card(
                  margin: const EdgeInsets.only(bottom: 10),
                  child: Padding(
                    padding: const EdgeInsets.all(14),
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Row(
                          crossAxisAlignment: CrossAxisAlignment.end,
                          children: [
                            Text('${p['name'] ?? ''}',
                                style: const TextStyle(
                                    fontSize: 16, fontWeight: FontWeight.bold)),
                            const SizedBox(width: 6),
                            Text('${p['duration_days'] ?? 0} 天有效',
                                style: const TextStyle(
                                    fontSize: 11, color: Colors.black45)),
                            const Spacer(),
                            Text('¥$price',
                                style: TextStyle(
                                    fontSize: 22,
                                    fontWeight: FontWeight.bold,
                                    color: primary)),
                          ],
                        ),
                        if ('${p['description'] ?? ''}'.isNotEmpty)
                          Padding(
                            padding: const EdgeInsets.only(top: 4),
                            child: Text('${p['description']}',
                                style: const TextStyle(
                                    fontSize: 12.5, color: Colors.black54)),
                          ),
                        Padding(
                          padding: const EdgeInsets.only(top: 6),
                          child: Text(
                            '含 ${p['quota_minutes']} 分钟面试 · ${p['report_credits']} 次复盘 · ${p['resume_parse_credits']} 次简历解析',
                            style: const TextStyle(
                                fontSize: 12, color: Colors.black54),
                          ),
                        ),
                        const SizedBox(height: 8),
                        ...features.map((f) => Padding(
                              padding: const EdgeInsets.only(bottom: 3),
                              child: Row(
                                children: [
                                  const Icon(Icons.check_circle,
                                      size: 14, color: Colors.teal),
                                  const SizedBox(width: 6),
                                  Expanded(
                                      child: Text('$f',
                                          style:
                                              const TextStyle(fontSize: 12.5))),
                                ],
                              ),
                            )),
                        const SizedBox(height: 10),
                        SizedBox(
                          width: double.infinity,
                          child: FilledButton(
                            onPressed: () => _buy(p),
                            style: FilledButton.styleFrom(
                                backgroundColor: primary),
                            child: const Text('立即开通'),
                          ),
                        ),
                      ],
                    ),
                  ),
                );
              }),
            // 我的订单
            Padding(
              padding: const EdgeInsets.fromLTRB(4, 12, 4, 8),
              child: Row(
                children: [
                  const Text('我的订单',
                      style: TextStyle(fontWeight: FontWeight.bold)),
                  const SizedBox(width: 6),
                  if (_orders != null)
                    Text('${_orders!.length}',
                        style: const TextStyle(
                            fontSize: 12, color: Colors.black45)),
                  const Spacer(),
                  TextButton(
                    onPressed: _refreshAll,
                    style: TextButton.styleFrom(
                        minimumSize: const Size(0, 30),
                        padding: const EdgeInsets.symmetric(horizontal: 8)),
                    child: const Text('刷新', style: TextStyle(fontSize: 12)),
                  ),
                ],
              ),
            ),
            if (_orders == null)
              const Padding(
                padding: EdgeInsets.all(16),
                child: Center(child: CircularProgressIndicator()),
              )
            else if (_recordsError.isNotEmpty && _orders!.isEmpty)
              _errorCard()
            else if (_orders!.isEmpty)
              const Card(
                child: Padding(
                  padding: EdgeInsets.all(16),
                  child: Text('还没有订单。购买任意套餐后，支付订单会显示在这里。',
                      style: TextStyle(fontSize: 13)),
                ),
              )
            else
              ..._orders!.map(_orderCard),
            // 权益流水
            const Padding(
              padding: EdgeInsets.fromLTRB(4, 12, 4, 8),
              child: Text('权益流水（最近 50 条）',
                  style: TextStyle(fontWeight: FontWeight.bold)),
            ),
            if (_logs == null)
              const Padding(
                padding: EdgeInsets.all(16),
                child: Center(child: CircularProgressIndicator()),
              )
            else if (_recordsError.isNotEmpty && _logs!.isEmpty)
              _errorCard()
            else if (_logs!.isEmpty)
              const Card(
                child: Padding(
                  padding: EdgeInsets.all(16),
                  child: Text('暂无权益流水。套餐发放、管理员调整或使用权益后，记录会显示在这里。',
                      style: TextStyle(fontSize: 13)),
                ),
              )
            else
              ..._logs!.map((log) => _logCard(log, {
                    for (final p in _plans ?? <Map<String, dynamic>>[])
                      '${p['code']}': '${p['name']}'
                  })),
            const SizedBox(height: 8),
            OutlinedButton.icon(
              onPressed: _logout,
              icon: const Icon(Icons.logout),
              label: const Text('退出登录'),
            ),
            const SizedBox(height: 24),
          ],
        ),
      ),
    );
  }

  Widget _errorCard() {
    return Card(
      child: Padding(
        padding: const EdgeInsets.all(16),
        child: Row(
          children: [
            Expanded(
              child: Text(
                '记录加载失败：${_recordsError.isEmpty ? '请稍后重试' : _recordsError}',
                style: const TextStyle(fontSize: 13, color: Colors.redAccent),
              ),
            ),
            TextButton(onPressed: _refreshAll, child: const Text('重试')),
          ],
        ),
      ),
    );
  }

  Widget _orderCard(Map<String, dynamic> order) {
    final status = '${order['status'] ?? ''}'.toLowerCase();
    final planCode = '${_pick(order, 'planCode', 'plan_code', '')}';
    final planName = '${_pick(order, 'planName', 'plan_name', '')}';
    final amount = _asInt(_pick(order, 'amountCents', 'amount_cents', 0));
    final days = _asInt(_pick(order, 'durationDays', 'duration_days', 0));
    final minutes = _asInt(_pick(order, 'quotaMinutes', 'quota_minutes', 0));
    final credits = _asInt(_pick(order, 'reportCredits', 'report_credits', 0));
    final resume =
        _asInt(_pick(order, 'resumeParseCredits', 'resume_parse_credits', 0));
    final provider = '${_pick(order, 'provider', 'channel', '')}';
    final paidAt = _pick(order, 'paidAt', 'paid_at');
    final color = _statusColor(status);
    return Card(
      margin: const EdgeInsets.only(bottom: 10),
      child: Padding(
        padding: const EdgeInsets.all(14),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(
              children: [
                Expanded(
                  child: Text(
                    planName.isNotEmpty ? planName : _planLabel(planCode),
                    style: const TextStyle(
                        fontSize: 15, fontWeight: FontWeight.bold),
                  ),
                ),
                Container(
                  padding:
                      const EdgeInsets.symmetric(horizontal: 8, vertical: 2),
                  decoration: BoxDecoration(
                    color: color.withOpacity(0.1),
                    borderRadius: BorderRadius.circular(999),
                  ),
                  child: Text(_statusLabel(status),
                      style: TextStyle(fontSize: 11, color: color)),
                ),
                const SizedBox(width: 8),
                Text('¥${(amount / 100).toStringAsFixed(2)}',
                    style: const TextStyle(
                        fontSize: 15, fontWeight: FontWeight.bold)),
              ],
            ),
            const SizedBox(height: 4),
            Text('订单号 ${order['id'] ?? '—'}',
                style: const TextStyle(fontSize: 11, color: Colors.black45)),
            const SizedBox(height: 2),
            Text(
              '权益快照：$days 天 · 面试 $minutes 分钟 · 复盘 $credits 次 · 简历解析 $resume 次',
              style: const TextStyle(fontSize: 12, color: Colors.black54),
            ),
            const SizedBox(height: 2),
            Text(
              '下单时间 ${_formatTime(_pick(order, 'createdAt', 'created_at'))}'
              '${paidAt != null ? ' · 支付时间 ${_formatTime(paidAt)}' : ''}'
              '${provider.isNotEmpty ? ' · 支付通道 ${provider == 'dummy' ? '测试通道' : provider}' : ''}',
              style: const TextStyle(fontSize: 11, color: Colors.black45),
            ),
          ],
        ),
      ),
    );
  }

  Widget _logCard(Map<String, dynamic> log, Map<String, String> planNames) {
    final deltas = _logDeltas(log);
    final balanceMinutes =
        _asInt(_pick(log, 'balanceMinutes', 'balance_minutes', 0));
    final balanceCredits =
        _asInt(_pick(log, 'balanceCredits', 'balance_credits', 0));
    final balanceResume =
        _asInt(_pick(log, 'balanceResumeCredits', 'balance_resume_credits', 0));
    final resume = _asInt(_pick(log, 'resumeCredits', 'resume_credits', 0));
    final kind = '${log['kind'] ?? ''}'.toUpperCase();
    final showResumeBalance =
        resume != 0 || balanceResume > 0 || kind == 'MIGRATION_GRANT';
    return Card(
      margin: const EdgeInsets.only(bottom: 10),
      child: Padding(
        padding: const EdgeInsets.all(14),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(
              children: [
                Expanded(
                  child: Text(
                    _logTitle(log, planNames),
                    style: const TextStyle(
                        fontSize: 14, fontWeight: FontWeight.bold),
                  ),
                ),
                Text(_formatTime(_pick(log, 'createdAt', 'created_at')),
                    style:
                        const TextStyle(fontSize: 11, color: Colors.black45)),
              ],
            ),
            const SizedBox(height: 6),
            Wrap(
              spacing: 6,
              runSpacing: 6,
              children: deltas.map((d) {
                final tone = d['tone'];
                final color = tone == 'plus'
                    ? Colors.green
                    : tone == 'minus'
                        ? Colors.redAccent
                        : Colors.black54;
                return Container(
                  padding:
                      const EdgeInsets.symmetric(horizontal: 8, vertical: 2),
                  decoration: BoxDecoration(
                    color: color.withOpacity(0.08),
                    borderRadius: BorderRadius.circular(999),
                  ),
                  child: Text('${d['label']} ${d['text']}',
                      style: TextStyle(fontSize: 11.5, color: color)),
                );
              }).toList(),
            ),
            const SizedBox(height: 4),
            Text(
              '变动后余额：面试 $balanceMinutes 分钟 · 复盘 $balanceCredits 次'
              '${showResumeBalance ? ' · 简历解析 $balanceResume 次' : ''}',
              style: const TextStyle(fontSize: 11, color: Colors.black45),
            ),
          ],
        ),
      ),
    );
  }

  Widget _quotaTile(String value, String label) {
    return Column(
      children: [
        Text(value,
            style: const TextStyle(fontSize: 22, fontWeight: FontWeight.bold)),
        const SizedBox(height: 2),
        Text(label,
            style: const TextStyle(fontSize: 11, color: Colors.black45)),
      ],
    );
  }
}
