/// 主页：历史 / 面试 / 知识库 / 我的 四个标签
import 'package:flutter/material.dart';
import 'package:intl/intl.dart';
import 'package:provider/provider.dart';

import '../core/api.dart';
import '../state/app_state.dart';
import 'account_page.dart';
import 'kb_page.dart';
import 'live_page.dart';
import 'report_page.dart';
import 'assistant_page.dart';
import 'offers_page.dart';
import 'pipeline_page.dart';
import 'practice_page.dart';
import 'rounds_page.dart';

class HomePage extends StatefulWidget {
  const HomePage({super.key});

  @override
  State<HomePage> createState() => _HomePageState();
}

class _HomePageState extends State<HomePage> {
  int _tab = 0;

  @override
  Widget build(BuildContext context) {
    final pages = [
      const HistoryTab(),
      InterviewTab(onGoAccount: () => setState(() => _tab = 3)),
      const KbTab(),
      const AccountTab(),
    ];
    return Scaffold(
      body: IndexedStack(index: _tab, children: pages),
      bottomNavigationBar: BottomNavigationBar(
        currentIndex: _tab,
        onTap: (i) => setState(() => _tab = i),
        type: BottomNavigationBarType.fixed,
        selectedItemColor: Theme.of(context).primaryColor,
        items: const [
          BottomNavigationBarItem(icon: Icon(Icons.history), label: '历史'),
          BottomNavigationBarItem(icon: Icon(Icons.mic), label: '面试'),
          BottomNavigationBarItem(icon: Icon(Icons.menu_book), label: '知识库'),
          BottomNavigationBarItem(icon: Icon(Icons.person), label: '我的'),
        ],
      ),
    );
  }
}

// ---------------- 面试入口 ----------------

class InterviewTab extends StatelessWidget {
  const InterviewTab({super.key, required this.onGoAccount});

  final VoidCallback onGoAccount;

  Future<void> _start(BuildContext context) async {
    final auth = context.read<AuthState>();
    final title = await showDialog<String>(
      context: context,
      builder: (ctx) {
        final controller = TextEditingController(text: '面试录音');
        return AlertDialog(
          title: const Text('开始实时面试'),
          content: TextField(
            controller: controller,
            autofocus: true,
            decoration: const InputDecoration(
              labelText: '本场名称',
              hintText: '如：字节后端二面',
              border: OutlineInputBorder(),
            ),
          ),
          actions: [
            TextButton(
                onPressed: () => Navigator.pop(ctx), child: const Text('取消')),
            FilledButton(
              onPressed: () => Navigator.pop(ctx, controller.text.trim()),
              child: const Text('开始'),
            ),
          ],
        );
      },
    );
    if (title == null || title.isEmpty) return;
    // flutter_lints 2.x 未识别 context.mounted 守卫；此处确在异步间隙后且已判空
    // ignore: use_build_context_synchronously
    if (!context.mounted) return;
    final navigator = Navigator.of(context);

    // 开始前先过配额
    try {
      await auth.api.post('/api/v2/interviews/precheck');
    } on ApiException catch (e) {
      if (!context.mounted) return;
      if (e.isQuota) {
        showDialog<void>(
          context: context,
          builder: (ctx) => AlertDialog(
            title: const Text('配额不足'),
            content: Text(e.message),
            actions: [
              TextButton(
                  onPressed: () => Navigator.pop(ctx), child: const Text('取消')),
              FilledButton(
                onPressed: () {
                  Navigator.pop(ctx);
                  onGoAccount();
                },
                child: const Text('去开通会员'),
              ),
            ],
          ),
        );
      } else if (context.mounted) {
        ScaffoldMessenger.of(context)
            .showSnackBar(SnackBar(content: Text(e.message)));
      }
      return;
    } catch (e) {
      if (context.mounted) {
        ScaffoldMessenger.of(context)
            .showSnackBar(SnackBar(content: Text('网络错误：$e')));
      }
      return;
    }
    // ignore: use_build_context_synchronously
    if (!context.mounted) return;
    await navigator.push(
      MaterialPageRoute(builder: (_) => LivePage(title: title)),
    );
    // 回来后刷新配额
    await auth.refresh();
  }

  @override
  Widget build(BuildContext context) {
    final user = context.watch<AuthState>().user;
    return Center(
      child: SingleChildScrollView(
        child: Column(
          mainAxisAlignment: MainAxisAlignment.center,
          children: [
            Container(
              padding: const EdgeInsets.all(28),
              decoration: BoxDecoration(
                color: Theme.of(context).primaryColor.withOpacity(0.08),
                shape: BoxShape.circle,
              ),
              child: Icon(Icons.mic_none,
                  size: 72, color: Theme.of(context).primaryColor),
            ),
            const SizedBox(height: 20),
            const Text(
              '开始面试后手机揣进口袋\n面试官说完，AI 流式给出参考回答',
              textAlign: TextAlign.center,
              style: TextStyle(color: Colors.black54, fontSize: 14, height: 1.6),
            ),
            const SizedBox(height: 8),
            Text(
              user == null
                  ? ''
                  : '剩余面试时长 ${user.quotaMinutes} 分钟 · 复盘 ${user.reportCredits} 次',
              style: const TextStyle(color: Colors.black45, fontSize: 12),
            ),
            const SizedBox(height: 24),
            FilledButton.icon(
              onPressed: () => _start(context),
              style: FilledButton.styleFrom(
                backgroundColor: Theme.of(context).primaryColor,
                padding:
                    const EdgeInsets.symmetric(horizontal: 36, vertical: 14),
              ),
              icon: const Icon(Icons.play_arrow),
              label: const Text('开始实时面试', style: TextStyle(fontSize: 16)),
            ),
            const SizedBox(height: 28),
            const _CareerEntryGrid(),
            const SizedBox(height: 24),
          ],
        ),
      ),
    );
  }
}

/// 求职管道工具入口（计划六五个精简页）
class _CareerEntryGrid extends StatelessWidget {
  const _CareerEntryGrid();

  static const List<Map<String, Object>> _entries = [
    {'icon': Icons.view_kanban_outlined, 'label': '求职管道', 'route': 'pipeline'},
    {'icon': Icons.event_note_outlined, 'label': '轮次日程', 'route': 'rounds'},
    {'icon': Icons.card_giftcard_outlined, 'label': 'Offer', 'route': 'offers'},
    {'icon': Icons.quiz_outlined, 'label': '刷题', 'route': 'practice'},
    {'icon': Icons.smart_toy_outlined, 'label': '问 AI', 'route': 'assistant'},
  ];

  void _open(BuildContext context, String route) {
    switch (route) {
      case 'pipeline':
        Navigator.of(context)
            .push(MaterialPageRoute(builder: (_) => const PipelinePage()));
        break;
      case 'rounds':
        Navigator.of(context)
            .push(MaterialPageRoute(builder: (_) => const RoundsPage()));
        break;
      case 'offers':
        Navigator.of(context)
            .push(MaterialPageRoute(builder: (_) => const OffersPage()));
        break;
      case 'practice':
        Navigator.of(context)
            .push(MaterialPageRoute(builder: (_) => const PracticePage()));
        break;
      case 'assistant':
        Navigator.of(context)
            .push(MaterialPageRoute(builder: (_) => const AssistantPage()));
        break;
    }
  }

  @override
  Widget build(BuildContext context) {
    return Padding(
      padding: const EdgeInsets.symmetric(horizontal: 24),
      child: Wrap(
        spacing: 12,
        runSpacing: 12,
        alignment: WrapAlignment.center,
        children: [
          for (final e in _entries)
            InkWell(
              onTap: () => _open(context, '${e['route']}'),
              borderRadius: BorderRadius.circular(12),
              child: Container(
                width: 96,
                padding: const EdgeInsets.symmetric(vertical: 14),
                decoration: BoxDecoration(
                  color: Colors.white,
                  borderRadius: BorderRadius.circular(12),
                  border: Border.all(color: Colors.grey.shade200),
                ),
                child: Column(
                  children: [
                    Icon(e['icon'] as IconData,
                        size: 28, color: Theme.of(context).primaryColor),
                    const SizedBox(height: 6),
                    Text('${e['label']}',
                        style: const TextStyle(fontSize: 12)),
                  ],
                ),
              ),
            ),
        ],
      ),
    );
  }
}

// ---------------- 历史记录 ----------------

class HistoryTab extends StatefulWidget {
  const HistoryTab({super.key});

  @override
  State<HistoryTab> createState() => _HistoryTabState();
}

class _HistoryTabState extends State<HistoryTab> {
  List<Map<String, dynamic>> _items = [];
  bool _loading = true;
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
      final data = await api.get('/api/v2/interviews');
      _items = (data as List).map((e) => Map<String, dynamic>.from(e as Map)).toList();
    } on ApiException catch (e) {
      _error = e.message;
    } catch (e) {
      _error = '加载失败：$e';
    }
    if (!mounted) return;
    setState(() => _loading = false);
  }

  static String _fmtDuration(num sec) {
    final m = (sec / 60).floor();
    final s = (sec % 60).round();
    return m > 0 ? '$m 分 ${s.toString().padLeft(2, '0')} 秒' : '$s 秒';
  }

  /// 兼容 epoch 秒与 ISO-8601 字符串（新版后端为 ISO）
  static DateTime _startedAt(Map<String, dynamic> it) {
    final v = it['started_at'] ?? it['startedAt'];
    if (v is num) {
      return DateTime.fromMillisecondsSinceEpoch(v.toInt() * 1000);
    }
    if (v is String) {
      final t = DateTime.tryParse(v);
      if (t != null) return t.toLocal();
    }
    return DateTime.fromMillisecondsSinceEpoch(0);
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(title: const Text('面试历史'), backgroundColor: Colors.white),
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
              : _items.isEmpty
                  ? const Center(
                      child: Text('还没有面试记录，去「面试」页开始第一场吧',
                          style: TextStyle(color: Colors.black45)))
                  : RefreshIndicator(
                      onRefresh: _load,
                      child: ListView.separated(
                        padding: const EdgeInsets.all(12),
                        itemCount: _items.length,
                        separatorBuilder: (_, __) => const SizedBox(height: 8),
                        itemBuilder: (context, i) {
                          final it = _items[i];
                          // 新版后端状态为大写（LIVE/FINISHED/FAILED），统一按小写展示
                          final status =
                              ((it['status'] ?? '') as String).toLowerCase();
                          final startedAt = _startedAt(it);
                          final hasReport =
                              it['has_report'] == true || it['hasReport'] == true;
                          final duration = (it['duration_sec'] ??
                                  it['durationSec'] ??
                                  0) as num;
                          final utterances =
                              it['utterance_count'] ?? it['utteranceCount'] ?? 0;
                          return Card(
                            margin: EdgeInsets.zero,
                            child: ListTile(
                              onTap: () async {
                                await Navigator.of(context).push(MaterialPageRoute(
                                  builder: (_) =>
                                      ReportPage(interviewId: it['id'] as String),
                                ));
                                _load();
                              },
                              title: Text((it['title'] ?? '面试录音') as String,
                                  maxLines: 1, overflow: TextOverflow.ellipsis),
                              subtitle: Text(
                                '${DateFormat('MM-dd HH:mm').format(startedAt)} · '
                                '${_fmtDuration(duration)} · '
                                '转写 $utterances 条',
                                style: const TextStyle(fontSize: 12),
                              ),
                              trailing: Row(
                                mainAxisSize: MainAxisSize.min,
                                children: [
                                  if (hasReport)
                                    const Padding(
                                      padding: EdgeInsets.only(right: 6),
                                      child: Icon(Icons.assessment,
                                          size: 18, color: Colors.indigo),
                                    ),
                                  Container(
                                    padding: const EdgeInsets.symmetric(
                                        horizontal: 8, vertical: 3),
                                    decoration: BoxDecoration(
                                      color: status == 'live'
                                          ? Colors.green.shade50
                                          : status == 'finished'
                                              ? Colors.blue.shade50
                                              : Colors.orange.shade50,
                                      borderRadius: BorderRadius.circular(999),
                                    ),
                                    child: Text(
                                      status == 'live'
                                          ? '进行中'
                                          : status == 'finished'
                                              ? '已结束'
                                              : '异常',
                                      style: TextStyle(
                                          fontSize: 11,
                                          color: status == 'live'
                                              ? Colors.green
                                              : status == 'finished'
                                                  ? Colors.blue
                                                  : Colors.orange),
                                    ),
                                  ),
                                ],
                              ),
                            ),
                          );
                        },
                      ),
                    ),
    );
  }
}
