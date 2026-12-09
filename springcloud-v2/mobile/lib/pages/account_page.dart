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

  @override
  void initState() {
    super.initState();
    _loadPlans();
    WidgetsBinding.instance.addPostFrameCallback((_) {
      context.read<AuthState>().refresh();
    });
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

  Future<void> _dummyPay(dynamic order, ScaffoldMessengerState messenger) async {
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
      final order = await api.post('/api/v2/payments/orders',
          body: {'planCode': plan['code']});
      if (order is! Map || !mounted) return;
      final payUrl = '${order['pay_url'] ?? order['payUrl'] ?? ''}';
      final amount = (((order['amount_cents'] ??
                  order['amountCents'] ??
                  0) as num) /
              100)
          .toStringAsFixed(2);
      final messenger = ScaffoldMessenger.of(context);
      await showDialog<void>(
        context: context,
        builder: (ctx) => AlertDialog(
          title: const Text('订单已创建'),
          content: Text(
              '方案：${plan['name']}\n金额：¥$amount\n状态：待支付\n\n'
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
      body: ListView(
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
                    ],
                  ),
                ],
              ),
            ),
          ),
          // 会员方案
          const Padding(
            padding: EdgeInsets.fromLTRB(4, 8, 4, 8),
            child: Text('会员方案', style: TextStyle(fontWeight: FontWeight.bold)),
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
              final price =
                  (((p['price_cents'] as num?) ?? 0) / 100).toStringAsFixed(0);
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
                                  fontSize: 16,
                                  fontWeight: FontWeight.bold)),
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
                                        style: const TextStyle(
                                            fontSize: 12.5))),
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
          const SizedBox(height: 8),
          OutlinedButton.icon(
            onPressed: _logout,
            icon: const Icon(Icons.logout),
            label: const Text('退出登录'),
          ),
          const SizedBox(height: 24),
        ],
      ),
    );
  }

  Widget _quotaTile(String value, String label) {
    return Column(
      children: [
        Text(value,
            style: const TextStyle(fontSize: 22, fontWeight: FontWeight.bold)),
        const SizedBox(height: 2),
        Text(label, style: const TextStyle(fontSize: 11, color: Colors.black45)),
      ],
    );
  }
}
