/// 刷题：题库推荐 / AI 生题 → 逐题作答 → AI 批改 → 自评标注 → 结束
/// 错题本/复盘统计/采纳入库/换题等完整能力在 Web 端
import 'dart:async';

import 'package:flutter/material.dart';
import 'package:provider/provider.dart';

import '../core/api.dart';
import '../core/career_ui.dart';
import '../state/app_state.dart';

class PracticePage extends StatefulWidget {
  const PracticePage({super.key});

  @override
  State<PracticePage> createState() => _PracticePageState();
}

class _PracticePageState extends State<PracticePage> {
  /// 页面阶段：idle（未开始）→ answering（作答中）→ finished（已结束）
  String _phase = 'idle';
  static const _sessions = '/api/v2/questions/practice-sessions';
  String? _sessionId;
  String _gradingMode = 'IMMEDIATE';
  String _newGradingMode = 'IMMEDIATE';
  Timer? _gradingTimer;
  bool _refreshing = false;
  bool _retrying = false;
  bool get _deferred => _gradingMode == 'AFTER_FINISH';
  bool get _pending => _records.any(
      (r) => r['gradingStatus'] == 'QUEUED' || r['gradingStatus'] == 'GRADING');
  List<Map<String, dynamic>> _records = [];
  int _index = 0;
  bool _loading = false;
  bool _submitting = false;
  bool _rating = false;
  bool _finishing = false;
  String? _error;
  final TextEditingController _answerController = TextEditingController();

  @override
  void dispose() {
    _gradingTimer?.cancel();
    _answerController.dispose();
    super.dispose();
  }

  /// 题库推荐开新会话：POST /practice-sessions {source: BANK_RECOMMEND, size: 10}
  Future<void> _startRecommend() =>
      _createSession('/api/v2/questions/practice-sessions', body: {
        'source': 'BANK_RECOMMEND',
        'size': 10,
        'gradingMode': _newGradingMode
      });

  /// AI 生题开新会话：POST /ai-generate {count: 5, requestId}（扣 aiQuestionGen 配额）
  Future<void> _startAiGenerate() =>
      _createSession('/api/v2/questions/ai-generate', body: {
        'count': 5,
        'gradingMode': _newGradingMode,
        'requestId': 'm${DateTime.now().millisecondsSinceEpoch}',
      });

  /// 恢复最近一个进行中会话：GET /practice-sessions?status=ONGOING → GET detail
  Future<void> _resumeSession() async {
    setState(() {
      _loading = true;
      _error = null;
    });
    final api = context.read<AuthState>().api;
    try {
      final data =
          await api.get('/api/v2/questions/practice-sessions?status=ONGOING');
      final sessions = (data as List)
          .map((e) => Map<String, dynamic>.from(e as Map))
          .toList();
      if (sessions.isEmpty) {
        _error = '没有进行中的刷题会话，先开始一轮吧';
      } else {
        await _openSession('${sessions.first['id']}');
      }
    } on ApiException catch (e) {
      _error = e.message;
    } catch (e) {
      _error = '加载失败：$e';
    }
    if (!mounted) return;
    setState(() => _loading = false);
  }

  /// 打开指定会话（恢复场景）：GET /practice-sessions/{id} → 含 records
  Future<void> _openSession(String sessionId) async {
    final api = context.read<AuthState>().api;
    try {
      final data =
          await api.get('/api/v2/questions/practice-sessions/$sessionId');
      if (!mounted) return;
      final session = Map<String, dynamic>.from(data as Map);
      _gradingMode = '${session['gradingMode'] ?? 'IMMEDIATE'}';
      _applySession(
        sessionId: '${session['id']}',
        records: (session['records'] as List?) ?? const [],
      );
      if ('${session['status'] ?? ''}' == 'FINISHED') {
        _phase = 'finished';
      } else {
        // 定位到第一个未作答的题；全部已答停最后一题
        var idx = 0;
        for (var i = 0; i < _records.length; i++) {
          idx = i;
          if (_records[i]['answered'] != true) break;
        }
        _index = idx;
        _phase = _records.isEmpty ? 'finished' : 'answering';
        _answerController.text = '${_records[_index]['userAnswer'] ?? ''}';
      }
      _error = null;
      _watchGrading();
    } on ApiException catch (e) {
      _error = e.message;
    } catch (e) {
      _error = '加载失败：$e';
    }
    if (!mounted) return;
    setState(() => _loading = false);
  }

  /// 统一开新会话：推荐走 PracticeSessionView（创建响应含 records），
  /// AI 生题走 AiGenerateView {generated, sessionId, records, error}
  Future<void> _createSession(String path,
      {required Map<String, dynamic> body}) async {
    setState(() {
      _loading = true;
      _error = null;
    });
    final api = context.read<AuthState>().api;
    try {
      final data = await api.post(path, body: body);
      if (!mounted) return;
      _gradingMode = _newGradingMode;
      if (path.endsWith('/ai-generate')) {
        final ok = data is Map && data['generated'] == true;
        if (!ok) {
          final err = data is Map ? data['error'] : null;
          _error = '${err ?? 'AI 服务暂不可用，可稍后重试'}';
        } else {
          final session = Map<String, dynamic>.from(data);
          _applySession(
            sessionId: '${session['sessionId']}',
            records: (session['records'] as List?) ?? const [],
          );
        }
      } else {
        final session = Map<String, dynamic>.from(data as Map);
        _applySession(
          sessionId: '${session['id']}',
          records: (session['records'] as List?) ?? const [],
        );
      }
    } on ApiException catch (e) {
      _error = e.message;
    } catch (e) {
      _error = '加载失败：$e';
    }
    if (!mounted) return;
    setState(() => _loading = false);
  }

  void _applySession({required String sessionId, required List records}) {
    _records = records.map((e) => Map<String, dynamic>.from(e as Map)).toList();
    _sessionId = sessionId;
    _index = 0;
    _phase = _records.isEmpty ? 'finished' : 'answering';
    _answerController.text = '';
    _error = null;
  }

  /// 提交作答：POST /answers {recordId, userAnswer} → {record, feedbackGenerated, error}
  /// 409 RECORD_ANSWERED/SESSION_FINISHED 直接展示后端 message
  Future<void> _submitAnswer() async {
    final record = _records[_index];
    final text = _answerController.text.trim();
    // 异步间隙前先取好 messenger/api，await 之后不再跨上下文使用 BuildContext
    final messenger = ScaffoldMessenger.of(context);
    if (text.isEmpty) {
      messenger.showSnackBar(const SnackBar(content: Text('请先写下你的作答')));
      return;
    }
    final api = context.read<AuthState>().api;
    setState(() => _submitting = true);
    try {
      final data = await api.post(
          '/api/v2/questions/practice-sessions/$_sessionId/answers',
          body: {'recordId': '${record['id']}', 'userAnswer': text});
      if (!mounted) return;
      if (data is Map) {
        final updated = data['record'];
        if (updated is Map) {
          setState(() {
            _records[_index] = Map<String, dynamic>.from(updated);
          });
        }
        if (_deferred && updated is Map) {
          final next = _records.indexWhere((r) => r['answered'] != true);
          if (next < 0) {
            await _finish(confirmEarly: false);
          } else {
            setState(() {
              _index = next;
              _answerController.clear();
            });
          }
        } else {
          _watchGrading();
        }
      }
    } on ApiException catch (e) {
      messenger.showSnackBar(SnackBar(content: Text(e.message)));
    } catch (e) {
      messenger.showSnackBar(SnackBar(content: Text('提交失败：$e')));
    }
    if (!mounted) return;
    setState(() => _submitting = false);
  }

  /// 自评标注：POST /self-rating {selfRating} → PracticeRecordView（重复提交可更新）
  Future<void> _rate(String rating) async {
    final record = _records[_index];
    final messenger = ScaffoldMessenger.of(context);
    final api = context.read<AuthState>().api;
    setState(() => _rating = true);
    try {
      final data = await api.post(
          '/api/v2/questions/practice-sessions/$_sessionId/records/${record['id']}/self-rating',
          body: {'selfRating': rating});
      if (data is Map) {
        if (!mounted) return;
        setState(() => _records = _records
            .map((item) => item['id'] == record['id']
                ? Map<String, dynamic>.from(data)
                : item)
            .toList());
      }
    } on ApiException catch (e) {
      messenger.showSnackBar(SnackBar(content: Text(e.message)));
    } catch (e) {
      messenger.showSnackBar(SnackBar(content: Text('提交失败：$e')));
    }
    if (!mounted) return;
    setState(() => _rating = false);
  }

  /// 结束会话：POST /finish → PracticeSessionView
  Future<void> _finish({bool confirmEarly = true}) async {
    if (_finishing) return;
    final remaining = _records.where((r) => r['answered'] != true).length;
    if (confirmEarly && remaining > 0) {
      final confirmed = await showDialog<bool>(
          context: context,
          builder: (context) => AlertDialog(
                title: const Text('提前交卷？'),
                content: Text('还有 $remaining 题未作答。'),
                actions: [
                  TextButton(
                      onPressed: () => Navigator.pop(context, false),
                      child: const Text('继续作答')),
                  FilledButton(
                      onPressed: () => Navigator.pop(context, true),
                      child: const Text('交卷'))
                ],
              ));
      if (confirmed != true) return;
    }
    if (!mounted) return;
    final messenger = ScaffoldMessenger.of(context);
    final api = context.read<AuthState>().api;
    setState(() => _finishing = true);
    try {
      final data = await api.post('$_sessions/$_sessionId/finish') as Map;
      if (!mounted) return;
      setState(() {
        _records = (data['records'] as List)
            .map((r) => Map<String, dynamic>.from(r as Map))
            .toList();
        _index = 0;
        _phase = 'finished';
      });
      _watchGrading();
    } on ApiException catch (e) {
      messenger.showSnackBar(SnackBar(content: Text(e.message)));
    } catch (e) {
      messenger.showSnackBar(SnackBar(content: Text('结束失败：$e')));
    }
    if (!mounted) return;
    setState(() => _finishing = false);
  }

  void _watchGrading() {
    if (!_pending || _gradingTimer?.isActive == true) return;
    _gradingTimer = Timer.periodic(const Duration(seconds: 2), (_) async {
      final sid = _sessionId;
      if (sid == null || !_pending) {
        _gradingTimer?.cancel();
        return;
      }
      if (_refreshing || _submitting || _finishing || _rating || _retrying) {
        return;
      }
      _refreshing = true;
      try {
        final data =
            await context.read<AuthState>().api.get('$_sessions/$sid') as Map;
        if (!mounted || _sessionId != sid) return;
        final updated = {
          for (final r in data['records'] as List)
            r['id']: Map<String, dynamic>.from(r as Map)
        };
        setState(() {
          _records = _records.map((record) {
            final next = updated[record['id']];
            if (!['QUEUED', 'GRADING'].contains(record['gradingStatus']) ||
                next == null) return record;
            if (record['gradingStatus'] == 'GRADING' &&
                next['gradingStatus'] == 'QUEUED') return record;
            return {
              ...record,
              'gradingStatus': next['gradingStatus'],
              'aiFeedback': next['aiFeedback']
            };
          }).toList();
        });
      } catch (_) {
        // 等待下一次刷新，保留已保存的答案与已获取的阅卷结果。
      } finally {
        _refreshing = false;
      }
    });
  }

  Future<void> _retryGrading(Map<String, dynamic> record) async {
    final sid = _sessionId;
    final messenger = ScaffoldMessenger.of(context);
    setState(() => _retrying = true);
    try {
      final data = await context
          .read<AuthState>()
          .api
          .post('$_sessions/$sid/records/${record['id']}/retry-grading') as Map;
      if (!mounted || _sessionId != sid) return;
      setState(() => _records = _records
          .map((r) =>
              r['id'] == record['id'] ? Map<String, dynamic>.from(data) : r)
          .toList());
      _watchGrading();
    } catch (_) {
      if (mounted) {
        messenger.showSnackBar(const SnackBar(content: Text('未能重新安排阅卷，请稍后重试')));
      }
    } finally {
      if (mounted) setState(() => _retrying = false);
    }
  }

  Future<void> _showHistory() async {
    setState(() => _loading = true);
    final api = context.read<AuthState>().api;
    final messenger = ScaffoldMessenger.of(context);
    final history = <Map<String, dynamic>>[];
    var page = 0;
    var hasMore = true;
    Future<void> load() async {
      final data = await api
          .get('$_sessions?status=FINISHED&size=20&page=$page') as List;
      history.addAll(data.map((r) => Map<String, dynamic>.from(r as Map)));
      hasMore = data.length == 20;
      page++;
    }

    try {
      await load();
      if (!mounted) return;
      setState(() => _loading = false);
      var loadingMore = false;
      final id = await showModalBottomSheet<String>(
          context: context,
          builder: (context) => StatefulBuilder(
                builder: (context, setSheetState) => SafeArea(
                    child: ListView(
                  padding: const EdgeInsets.all(16),
                  children: [
                    Text('刷题历史', style: Theme.of(context).textTheme.titleLarge),
                    if (history.isEmpty)
                      const ListTile(title: Text('还没有已交卷的练习')),
                    for (final item in history)
                      ListTile(
                        title: Text(item['source'] == 'AI_GENERATED'
                            ? 'AI 生题'
                            : item['source'] == 'MANUAL'
                                ? '手动组卷'
                                : '题库推荐'),
                        subtitle: Text(
                            '${item['finishedAt'] ?? item['createdAt'] ?? ''}'),
                        trailing: const Icon(Icons.chevron_right),
                        onTap: () => Navigator.pop(context, '${item['id']}'),
                      ),
                    if (hasMore)
                      TextButton(
                          onPressed: loadingMore
                              ? null
                              : () async {
                                  setSheetState(() => loadingMore = true);
                                  try {
                                    await load();
                                  } catch (_) {
                                    if (mounted) {
                                      messenger.showSnackBar(const SnackBar(
                                          content: Text('加载失败，请重试')));
                                    }
                                  }
                                  if (context.mounted) {
                                    setSheetState(() => loadingMore = false);
                                  }
                                },
                          child: Text(loadingMore ? '加载中…' : '加载更多')),
                  ],
                )),
              ));
      if (!mounted || id == null) return;
      setState(() => _loading = true);
      await _openSession(id);
    } catch (_) {
      if (mounted) {
        messenger.showSnackBar(const SnackBar(content: Text('历史记录加载失败，请重试')));
      }
    } finally {
      if (mounted) setState(() => _loading = false);
    }
  }

  void _backToIdle() {
    _gradingTimer?.cancel();
    setState(() {
      _phase = 'idle';
      _sessionId = null;
      _records = [];
      _index = 0;
      _error = null;
    });
  }

  int _countByRating(String rating) {
    var n = 0;
    for (final r in _records) {
      if (r['selfRating'] == rating) n++;
    }
    return n;
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(
        title: const Text('刷题', style: TextStyle(fontSize: 17)),
        backgroundColor: Colors.white,
        actions: [
          if (_phase == 'answering')
            TextButton(
              onPressed:
                  _finishing || _submitting || _rating ? null : () => _finish(),
              child: const Text('交卷', style: TextStyle(fontSize: 13)),
            ),
          const SizedBox(width: 4),
        ],
      ),
      body: _loading
          ? const Center(child: CircularProgressIndicator())
          : (_error != null && _phase == 'idle')
              ? Center(
                  child: Column(
                    mainAxisSize: MainAxisSize.min,
                    children: [
                      Text(_error!,
                          textAlign: TextAlign.center,
                          style: const TextStyle(color: Colors.red)),
                      const SizedBox(height: 12),
                      TextButton(
                          onPressed: () => setState(() => _error = null),
                          child: const Text('返回')),
                    ],
                  ),
                )
              : _phase == 'idle'
                  ? _buildIdle(context)
                  : _phase == 'answering'
                      ? _buildAnswering(context)
                      : _buildFinished(context),
    );
  }

  Widget _buildIdle(BuildContext context) {
    final primary = Theme.of(context).primaryColor;
    return Center(
      child: SingleChildScrollView(
          padding: const EdgeInsets.all(16),
          child: Column(
            mainAxisAlignment: MainAxisAlignment.center,
            children: [
              Icon(Icons.quiz_outlined,
                  size: 72, color: primary.withOpacity(0.6)),
              const SizedBox(height: 20),
              const Text(
                '按你的职位方向推荐题库真题\n逐题作答后 AI 批改并给出改进建议',
                textAlign: TextAlign.center,
                style: TextStyle(color: Colors.black54, height: 1.6),
              ),
              const SizedBox(height: 20),
              DropdownButton<String>(
                value: _newGradingMode,
                items: const [
                  DropdownMenuItem(value: 'IMMEDIATE', child: Text('提交后立即阅卷')),
                  DropdownMenuItem(
                      value: 'AFTER_FINISH', child: Text('答完后统一阅卷')),
                ],
                onChanged: (value) {
                  if (value != null) setState(() => _newGradingMode = value);
                },
              ),
              const SizedBox(height: 16),
              FilledButton.icon(
                onPressed: _startRecommend,
                style: FilledButton.styleFrom(
                  backgroundColor: primary,
                  padding:
                      const EdgeInsets.symmetric(horizontal: 32, vertical: 14),
                ),
                icon: const Icon(Icons.play_arrow),
                label:
                    const Text('开始刷题（推荐 10 题）', style: TextStyle(fontSize: 15)),
              ),
              const SizedBox(height: 12),
              OutlinedButton.icon(
                onPressed: _startAiGenerate,
                icon: const Icon(Icons.auto_awesome, size: 18),
                label: const Text('AI 针对性生题（扣 1 次额度）'),
              ),
              const SizedBox(height: 12),
              TextButton.icon(
                onPressed: _resumeSession,
                icon: const Icon(Icons.restore, size: 18),
                label: const Text('恢复上次未完成的会话'),
              ),
              TextButton.icon(
                  onPressed: _showHistory,
                  icon: const Icon(Icons.history),
                  label: const Text('刷题历史')),
            ],
          )),
    );
  }

  Widget _buildAnswering(BuildContext context) {
    final record = _records[_index];
    final answered = record['answered'] == true;
    return Column(
      children: [
        LinearProgressIndicator(
          value: (_index + 1) / _records.length,
          backgroundColor: Colors.grey.shade200,
          valueColor:
              AlwaysStoppedAnimation<Color>(Theme.of(context).primaryColor),
        ),
        Expanded(
          child: ListView(
            padding: const EdgeInsets.all(12),
            children: [
              _questionCard(context, record),
              const SizedBox(height: 10),
              if (!answered)
                _answerInput(context)
              else
                _feedbackCard(context, record),
              if (answered && !_deferred) ...[
                const SizedBox(height: 10),
                _selfRatingRow(context, record),
              ],
            ],
          ),
        ),
        _navBar(context, answered),
      ],
    );
  }

  Widget _questionCard(BuildContext context, Map<String, dynamic> record) {
    final type = '${record['type'] ?? ''}';
    final difficulty = '${record['difficulty'] ?? ''}';
    final tags = (record['tags'] as List?) ?? const [];
    final generated = record['generatedQuestion'] != null;
    return Card(
      margin: EdgeInsets.zero,
      child: Padding(
        padding: const EdgeInsets.all(14),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(
              children: [
                Text('第 ${_index + 1}/${_records.length} 题',
                    style: TextStyle(
                        fontSize: 12, color: Theme.of(context).primaryColor)),
                const SizedBox(width: 8),
                StatusBadge(
                    label: kQuestionTypeLabels[type] ?? type,
                    color: Colors.indigo),
                const SizedBox(width: 6),
                StatusBadge(
                  label: kDifficultyLabels[difficulty] ?? difficulty,
                  color: difficulty == 'HARD'
                      ? Colors.red
                      : difficulty == 'MEDIUM'
                          ? Colors.orange
                          : Colors.green,
                ),
                const Spacer(),
                if (generated)
                  const Text('AI 题',
                      style: TextStyle(fontSize: 11, color: Colors.deepPurple)),
              ],
            ),
            const SizedBox(height: 10),
            Text('${record['title'] ?? ''}',
                style:
                    const TextStyle(fontSize: 15, fontWeight: FontWeight.w600)),
            const SizedBox(height: 8),
            Text('${record['content'] ?? ''}',
                style: const TextStyle(fontSize: 13.5, height: 1.6)),
            if (tags.isNotEmpty)
              Padding(
                padding: const EdgeInsets.only(top: 8),
                child: Wrap(
                  spacing: 6,
                  runSpacing: 4,
                  children: [
                    for (final t in tags)
                      Chip(
                        label: Text('$t', style: const TextStyle(fontSize: 11)),
                        visualDensity: VisualDensity.compact,
                      ),
                  ],
                ),
              ),
          ],
        ),
      ),
    );
  }

  Widget _answerInput(BuildContext context) {
    return Card(
      margin: EdgeInsets.zero,
      child: Padding(
        padding: const EdgeInsets.all(14),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            const Text('我的作答',
                style: TextStyle(fontSize: 13, fontWeight: FontWeight.w600)),
            const SizedBox(height: 8),
            TextField(
              controller: _answerController,
              maxLines: 8,
              minLines: 4,
              decoration: const InputDecoration(
                hintText: '写下你的思路与答案',
                border: OutlineInputBorder(),
              ),
            ),
            const SizedBox(height: 10),
            SizedBox(
              width: double.infinity,
              child: FilledButton.icon(
                onPressed: _submitting ? null : _submitAnswer,
                style: FilledButton.styleFrom(
                    backgroundColor: Theme.of(context).primaryColor),
                icon: _submitting
                    ? const SizedBox(
                        width: 16,
                        height: 16,
                        child: CircularProgressIndicator(
                            strokeWidth: 2, color: Colors.white))
                    : const Icon(Icons.send, size: 18),
                label: Text(_submitting ? '保存中…' : '提交作答'),
              ),
            ),
          ],
        ),
      ),
    );
  }

  /// 批改结果卡：我的作答回显 + aiFeedback（score/verdict/亮点/差距/对照/建议）+ 参考答案
  Widget _feedbackCard(BuildContext context, Map<String, dynamic> record) {
    final feedback = record['aiFeedback'];
    final reference = record['referenceAnswer'];
    final userAnswer = '${record['userAnswer'] ?? ''}';
    return Card(
      margin: EdgeInsets.zero,
      child: Padding(
        padding: const EdgeInsets.all(14),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            const Text('我的作答',
                style: TextStyle(fontSize: 13, fontWeight: FontWeight.w600)),
            const SizedBox(height: 6),
            Container(
              width: double.infinity,
              padding: const EdgeInsets.all(10),
              decoration: BoxDecoration(
                color: const Color(0xFFF7F8FC),
                borderRadius: BorderRadius.circular(8),
              ),
              child: Text(userAnswer,
                  style: const TextStyle(fontSize: 13, height: 1.5)),
            ),
            const Divider(height: 22),
            if (feedback is Map)
              ..._feedbackBody(context, feedback)
            else if (record['answered'] == true) ...[
              Text(const {
                    'DEFERRED': '交卷后统一阅卷',
                    'QUEUED': '等待阅卷',
                    'GRADING': '正在阅卷，可以先继续答题',
                    'FAILED': '阅卷失败，答案已保存',
                  }[record['gradingStatus']] ??
                  '这道题还没有阅卷结果'),
              if (!(_deferred && _phase == 'answering') &&
                  (record['gradingStatus'] == null ||
                      ['FAILED', 'NOT_GRADED']
                          .contains(record['gradingStatus'])))
                TextButton(
                    onPressed: _retrying ? null : () => _retryGrading(record),
                    child: const Text('重新阅卷')),
            ],
            if (reference != null && '$reference'.isNotEmpty) ...[
              const Divider(height: 22),
              const Text('参考答案',
                  style: TextStyle(fontSize: 13, fontWeight: FontWeight.w600)),
              const SizedBox(height: 6),
              Text('$reference',
                  style: const TextStyle(fontSize: 13, height: 1.6)),
            ],
          ],
        ),
      ),
    );
  }

  List<Widget> _feedbackBody(BuildContext context, Map feedback) {
    final primary = Theme.of(context).primaryColor;
    final score = feedback['score'];
    return [
      Row(
        children: [
          Text('AI 批改',
              style: TextStyle(
                  fontSize: 13, fontWeight: FontWeight.w600, color: primary)),
          const Spacer(),
          Text(
            score is num ? '${score.toInt()} 分' : '-',
            style: TextStyle(
                fontSize: 18, fontWeight: FontWeight.w700, color: primary),
          ),
          const SizedBox(width: 8),
          _verdictBadge('${feedback['verdict'] ?? ''}'),
        ],
      ),
      const SizedBox(height: 10),
      JsonBlock(data: feedback),
    ];
  }

  Widget _verdictBadge(String verdict) {
    String label;
    Color color;
    if (verdict == 'GOOD') {
      label = '答得不错';
      color = Colors.green;
    } else if (verdict == 'PARTIAL') {
      label = '部分正确';
      color = Colors.orange;
    } else if (verdict == 'POOR') {
      label = '未达预期';
      color = Colors.red;
    } else {
      return const SizedBox.shrink();
    }
    return StatusBadge(label: label, color: color);
  }

  Widget _selfRatingRow(BuildContext context, Map<String, dynamic> record) {
    final current = '${record['selfRating'] ?? ''}';
    return Card(
      margin: EdgeInsets.zero,
      child: Padding(
        padding: const EdgeInsets.all(14),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            const Text('自评标注',
                style: TextStyle(fontSize: 13, fontWeight: FontWeight.w600)),
            const SizedBox(height: 10),
            Row(
              children: [
                for (final entry in kSelfRatingLabels.entries)
                  Expanded(
                    child: Padding(
                      padding:
                          EdgeInsets.only(right: entry.key == 'FAILED' ? 0 : 8),
                      child: OutlinedButton(
                        onPressed: _rating ? null : () => _rate(entry.key),
                        style: OutlinedButton.styleFrom(
                          backgroundColor: current == entry.key
                              ? (entry.key == 'MASTERED'
                                  ? Colors.green.withOpacity(0.12)
                                  : entry.key == 'FUZZY'
                                      ? Colors.orange.withOpacity(0.12)
                                      : Colors.red.withOpacity(0.12))
                              : null,
                          side: BorderSide(
                            color: current == entry.key
                                ? (entry.key == 'MASTERED'
                                    ? Colors.green
                                    : entry.key == 'FUZZY'
                                        ? Colors.orange
                                        : Colors.red)
                                : Colors.grey.shade300,
                          ),
                        ),
                        child: Text(entry.value,
                            style: const TextStyle(fontSize: 13)),
                      ),
                    ),
                  ),
              ],
            ),
            if (current.isNotEmpty)
              Padding(
                padding: const EdgeInsets.only(top: 6),
                child: Text('当前自评：${kSelfRatingLabels[current] ?? current}',
                    style:
                        const TextStyle(fontSize: 12, color: Colors.black45)),
              ),
          ],
        ),
      ),
    );
  }

  /// 底部导航：未作答时"下一题"禁用（强制作答闭环）；最后一题为"完成刷题"
  Widget _navBar(BuildContext context, bool answered) {
    final isLast = _index >= _records.length - 1;
    return Container(
      color: Colors.white,
      padding: const EdgeInsets.fromLTRB(16, 8, 16, 8),
      child: Row(
        children: [
          if (_index > 0)
            TextButton(
              onPressed: _submitting || _rating || _finishing
                  ? null
                  : () => setState(() {
                        _index--;
                        _answerController.text =
                            '${_records[_index]['userAnswer'] ?? ''}';
                      }),
              child: const Text('上一题'),
            ),
          const Spacer(),
          if (!isLast)
            FilledButton(
              onPressed: answered && !_submitting && !_rating && !_finishing
                  ? () => setState(() {
                        _index++;
                        _answerController.text = '';
                      })
                  : null,
              style: FilledButton.styleFrom(
                  backgroundColor: Theme.of(context).primaryColor),
              child: const Text('下一题'),
            )
          else
            FilledButton.icon(
              onPressed: answered && !_submitting && !_rating && !_finishing
                  ? () => _finish()
                  : null,
              style: FilledButton.styleFrom(
                  backgroundColor: Theme.of(context).primaryColor),
              icon: _finishing
                  ? const SizedBox(
                      width: 14,
                      height: 14,
                      child: CircularProgressIndicator(
                          strokeWidth: 2, color: Colors.white))
                  : const Icon(Icons.flag, size: 16),
              label: const Text('完成刷题'),
            ),
        ],
      ),
    );
  }

  Widget _buildFinished(BuildContext context) {
    final total = _records.length;
    var answeredCount = 0;
    for (final r in _records) {
      if (r['answered'] == true) answeredCount++;
    }
    final scores = _records
        .map((r) => r['aiFeedback'])
        .whereType<Map>()
        .map((feedback) => feedback['score'])
        .whereType<num>()
        .toList();
    final average = scores.isEmpty
        ? null
        : (scores.reduce((a, b) => a + b) / scores.length).round();
    final record = _records.isEmpty ? null : _records[_index];
    return ListView(padding: const EdgeInsets.all(16), children: [
      Text('本轮刷题结果', style: Theme.of(context).textTheme.titleLarge),
      const SizedBox(height: 8),
      Text('共 $total 题 · 已答 $answeredCount 题 · 已阅 ${scores.length} 题'),
      if (average != null) Text('已阅平均分 $average'),
      if (_pending) const Text('正在阅卷，结果将自动更新'),
      Text(
          '已掌握 ${_countByRating('MASTERED')} · 模糊 ${_countByRating('FUZZY')} · 未掌握 ${_countByRating('FAILED')}'),
      const SizedBox(height: 12),
      Wrap(spacing: 8, children: [
        for (var i = 0; i < total; i++)
          ChoiceChip(
            label: Text('${i + 1}'),
            selected: i == _index,
            onSelected: (_) => setState(() => _index = i),
          ),
      ]),
      if (record != null) ...[
        _questionCard(context, record),
        const SizedBox(height: 10),
        if (record['answered'] != true) const Text('本题未作答，不计入平均分。'),
        if (record['answered'] == true || record['referenceAnswer'] != null)
          _feedbackCard(context, record),
        if (record['answered'] == true) ...[
          const SizedBox(height: 10),
          _selfRatingRow(context, record),
        ],
      ],
      const SizedBox(height: 16),
      OutlinedButton(onPressed: _backToIdle, child: const Text('返回刷题首页')),
    ]);
  }
}
