/// 刷题：题库推荐 / AI 生题 → 逐题作答 → AI 批改 → 自评标注 → 结束
/// 错题本/复盘统计/采纳入库/换题等完整能力在 Web 端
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
  String? _sessionId;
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
    _answerController.dispose();
    super.dispose();
  }

  /// 题库推荐开新会话：POST /practice-sessions {source: BANK_RECOMMEND, size: 10}
  Future<void> _startRecommend() => _createSession(
      '/api/v2/questions/practice-sessions',
      body: {'source': 'BANK_RECOMMEND', 'size': 10});

  /// AI 生题开新会话：POST /ai-generate {count: 5, requestId}（扣 aiQuestionGen 配额）
  Future<void> _startAiGenerate() => _createSession('/api/v2/questions/ai-generate',
      body: {
        'count': 5,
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
      final session = Map<String, dynamic>.from(data as Map);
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
        _answerController.text =
            '${_records[_index]['userAnswer'] ?? ''}';
      }
      _error = null;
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

  void _applySession(
      {required String sessionId, required List records}) {
    _records = records
        .map((e) => Map<String, dynamic>.from(e as Map))
        .toList();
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
      messenger
          .showSnackBar(const SnackBar(content: Text('请先写下你的作答')));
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
        if (data['feedbackGenerated'] == false && data['error'] != null) {
          messenger
              .showSnackBar(SnackBar(content: Text('${data['error']}')));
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
        setState(() => _records[_index] = Map<String, dynamic>.from(data));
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
  Future<void> _finish() async {
    final messenger = ScaffoldMessenger.of(context);
    final api = context.read<AuthState>().api;
    setState(() => _finishing = true);
    try {
      await api
          .post('/api/v2/questions/practice-sessions/$_sessionId/finish');
      if (!mounted) return;
      setState(() => _phase = 'finished');
    } on ApiException catch (e) {
      messenger.showSnackBar(SnackBar(content: Text(e.message)));
    } catch (e) {
      messenger.showSnackBar(SnackBar(content: Text('结束失败：$e')));
    }
    if (!mounted) return;
    setState(() => _finishing = false);
  }

  void _backToIdle() {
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
              onPressed: _finishing ? null : _finish,
              child: const Text('结束', style: TextStyle(fontSize: 13)),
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
      child: Column(
        mainAxisAlignment: MainAxisAlignment.center,
        children: [
          Icon(Icons.quiz_outlined, size: 72, color: primary.withOpacity(0.6)),
          const SizedBox(height: 20),
          const Text(
            '按你的职位方向推荐题库真题\n逐题作答后 AI 批改并给出改进建议',
            textAlign: TextAlign.center,
            style: TextStyle(color: Colors.black54, height: 1.6),
          ),
          const SizedBox(height: 28),
          FilledButton.icon(
            onPressed: _startRecommend,
            style: FilledButton.styleFrom(
              backgroundColor: primary,
              padding:
                  const EdgeInsets.symmetric(horizontal: 32, vertical: 14),
            ),
            icon: const Icon(Icons.play_arrow),
            label: const Text('开始刷题（推荐 10 题）',
                style: TextStyle(fontSize: 15)),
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
        ],
      ),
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
          valueColor: AlwaysStoppedAnimation<Color>(
              Theme.of(context).primaryColor),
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
              if (answered) ...[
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
                        fontSize: 12,
                        color: Theme.of(context).primaryColor)),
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
                      style:
                          TextStyle(fontSize: 11, color: Colors.deepPurple)),
              ],
            ),
            const SizedBox(height: 10),
            Text('${record['title'] ?? ''}',
                style: const TextStyle(
                    fontSize: 15, fontWeight: FontWeight.w600)),
            const SizedBox(height: 8),
            Text('${record['content'] ?? ''}',
                style:
                    const TextStyle(fontSize: 13.5, height: 1.6)),
            if (tags.isNotEmpty)
              Padding(
                padding: const EdgeInsets.only(top: 8),
                child: Wrap(
                  spacing: 6,
                  runSpacing: 4,
                  children: [
                    for (final t in tags)
                      Chip(
                        label: Text('$t',
                            style: const TextStyle(fontSize: 11)),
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
                style: TextStyle(
                    fontSize: 13, fontWeight: FontWeight.w600)),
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
                label: Text(_submitting ? 'AI 批改中…' : '提交作答'),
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
                style: TextStyle(
                    fontSize: 13, fontWeight: FontWeight.w600)),
            const SizedBox(height: 6),
            Container(
              width: double.infinity,
              padding: const EdgeInsets.all(10),
              decoration: BoxDecoration(
                color: const Color(0xFFF7F8FC),
                borderRadius: BorderRadius.circular(8),
              ),
              child: Text(userAnswer,
                  style:
                      const TextStyle(fontSize: 13, height: 1.5)),
            ),
            const Divider(height: 22),
            if (feedback is Map)
              ..._feedbackBody(context, feedback)
            else
              const Text('AI 批改暂不可用，作答已保存',
                  style: TextStyle(fontSize: 12.5, color: Colors.black38)),
            if (reference != null && '$reference'.isNotEmpty) ...[
              const Divider(height: 22),
              const Text('参考答案',
                  style: TextStyle(
                      fontSize: 13, fontWeight: FontWeight.w600)),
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
                  fontSize: 13,
                  fontWeight: FontWeight.w600,
                  color: primary)),
          const Spacer(),
          Text(
            score is num ? '${score.toInt()} 分' : '-',
            style: TextStyle(
                fontSize: 18,
                fontWeight: FontWeight.w700,
                color: primary),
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
                style: TextStyle(
                    fontSize: 13, fontWeight: FontWeight.w600)),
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
              onPressed: () => setState(() {
                _index--;
                _answerController.text =
                    '${_records[_index]['userAnswer'] ?? ''}';
              }),
              child: const Text('上一题'),
            ),
          const Spacer(),
          if (!isLast)
            FilledButton(
              onPressed: answered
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
              onPressed:
                  answered && !_finishing ? _finish : null,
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
    return Center(
      child: Column(
        mainAxisAlignment: MainAxisAlignment.center,
        children: [
          const Icon(Icons.emoji_events_outlined,
              size: 64, color: Colors.amber),
          const SizedBox(height: 16),
          const Text('本轮刷题完成',
              style: TextStyle(fontSize: 18, fontWeight: FontWeight.w600)),
          const SizedBox(height: 16),
          Text('共 $total 题 · 已作答 $answeredCount 题',
              style:
                  const TextStyle(fontSize: 14, color: Colors.black54)),
          const SizedBox(height: 8),
          Text(
            '已掌握 ${_countByRating('MASTERED')} · '
            '模糊 ${_countByRating('FUZZY')} · '
            '未掌握 ${_countByRating('FAILED')}',
            style: const TextStyle(fontSize: 14, color: Colors.black54),
          ),
          const SizedBox(height: 8),
          const Text('错题本与薄弱点分析在 Web 端「复盘」页查看',
              style: TextStyle(fontSize: 12, color: Colors.black38)),
          const SizedBox(height: 24),
          FilledButton(
            onPressed: _backToIdle,
            style: FilledButton.styleFrom(
                backgroundColor: Theme.of(context).primaryColor),
            child: const Text('再来一轮'),
          ),
        ],
      ),
    );
  }
}
