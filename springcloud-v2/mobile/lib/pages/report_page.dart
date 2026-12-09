/// 复盘报告页：评分 + 维度 + 错误点 + 理想回答 + 转写回看 + 音频回放
import 'dart:async';

import 'package:flutter/material.dart';
import 'package:intl/intl.dart';
import 'package:just_audio/just_audio.dart';
import 'package:provider/provider.dart';

import '../core/api.dart';
import '../core/config.dart';
import '../state/app_state.dart';

class ReportPage extends StatefulWidget {
  const ReportPage({super.key, required this.interviewId});

  final String interviewId;

  @override
  State<ReportPage> createState() => _ReportPageState();
}

class _ReportPageState extends State<ReportPage> {
  Map<String, dynamic>? _interview;
  List<Map<String, dynamic>> _utterances = [];
  List<Map<String, dynamic>> _answers = [];
  Map<String, dynamic>? _report; // report_json
  num? _totalScore;
  String _reportStatus = 'none';
  String? _error;
  bool _loading = true;
  int _pollCount = 0;
  Timer? _poll;

  final AudioPlayer _player = AudioPlayer();
  bool _audioOk = false;
  Duration _position = Duration.zero;

  @override
  void initState() {
    super.initState();
    _load();
    _initAudio();
    _player.positionStream.listen((p) {
      if (mounted) setState(() => _position = p);
    });
  }

  @override
  void dispose() {
    _poll?.cancel();
    _player.dispose();
    super.dispose();
  }

  Future<void> _load() async {
    final api = context.read<AuthState>().api;
    try {
      final detail = await api.get('/api/v2/interviews/${widget.interviewId}');
      if (detail is Map) {
        // 新版状态为大写，统一小写便于展示与轮询判断
        final iv = Map<String, dynamic>.from(detail['interview'] as Map);
        iv['status'] = '${iv['status'] ?? ''}'.toLowerCase();
        _interview = iv;
        _utterances = (detail['utterances'] as List)
            .map((e) => _normalizeUtterance(Map<String, dynamic>.from(e as Map)))
            .toList();
        _answers = (detail['answers'] as List)
            .map((e) => _normalizeAnswer(Map<String, dynamic>.from(e as Map)))
            .toList();
      }
      final rep = await api.get('/api/v2/interviews/${widget.interviewId}/report');
      if (rep is Map) {
        _reportStatus = '${rep['status']}';
        _totalScore = rep['total_score'] as num?;
        _report = rep['report'] is Map
            ? Map<String, dynamic>.from(rep['report'] as Map)
            : null;
      }
      _error = null;
    } on ApiException catch (e) {
      _error = e.message;
    } catch (e) {
      _error = '加载失败：$e';
    }
    if (!mounted) return;
    setState(() => _loading = false);
    _maybePoll();
  }

  /// 新版后端为 camelCase（startMs/endMs），补一份 snake_case 供页面读取
  static Map<String, dynamic> _normalizeUtterance(Map<String, dynamic> m) {
    m['start_ms'] = m['start_ms'] ?? m['startMs'];
    m['end_ms'] = m['end_ms'] ?? m['endMs'];
    return m;
  }

  static Map<String, dynamic> _normalizeAnswer(Map<String, dynamic> m) {
    m['question_text'] = m['question_text'] ?? m['questionText'];
    m['answer_text'] = m['answer_text'] ?? m['answerText'];
    return m;
  }

  /// 报告未就绪时轮询（自动生成通常 1 分钟内完成，最多轮询 3 分钟）
  void _maybePoll() {
    final status = (_interview?['status'] ?? '') as String;
    if (_reportStatus == 'ready' || status != 'finished') return;
    if (_pollCount >= 36) return;
    _poll?.cancel();
    _poll = Timer(const Duration(seconds: 5), () {
      _pollCount++;
      _loadReportOnly();
    });
  }

  Future<void> _loadReportOnly() async {
    final api = context.read<AuthState>().api;
    try {
      final rep = await api.get('/api/v2/interviews/${widget.interviewId}/report');
      if (rep is Map) {
        _reportStatus = '${rep['status']}';
        _totalScore = rep['total_score'] as num?;
        _report = rep['report'] is Map
            ? Map<String, dynamic>.from(rep['report'] as Map)
            : null;
      }
      if (!mounted) return;
      setState(() {});
      _maybePoll();
    } catch (_) {
      _maybePoll();
    }
  }

  Future<void> _regen() async {
    final ok = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: const Text('重新生成报告？'),
        content: const Text('将消耗 1 次复盘额度。'),
        actions: [
          TextButton(
              onPressed: () => Navigator.pop(ctx, false),
              child: const Text('取消')),
          FilledButton(
              onPressed: () => Navigator.pop(ctx, true),
              child: const Text('生成')),
        ],
      ),
    );
    if (ok != true || !mounted) return;
    final auth = context.read<AuthState>();
    try {
      await auth.api.post('/api/v2/interviews/${widget.interviewId}/report');
      _reportStatus = 'none';
      _pollCount = 0;
      if (mounted) {
        ScaffoldMessenger.of(context).showSnackBar(
            const SnackBar(content: Text('已提交生成，稍候自动刷新')));
      }
      _maybePoll();
    } on ApiException catch (e) {
      if (!mounted) return;
      if (e.isQuota) {
        showDialog<void>(
          context: context,
          builder: (ctx) => AlertDialog(
            title: const Text('复盘额度不足'),
            content: Text(e.message),
            actions: [
              TextButton(
                  onPressed: () => Navigator.pop(ctx),
                  child: const Text('知道了')),
            ],
          ),
        );
      } else {
        ScaffoldMessenger.of(context)
            .showSnackBar(SnackBar(content: Text(e.message)));
      }
    } catch (e) {
      if (mounted) {
        ScaffoldMessenger.of(context)
            .showSnackBar(SnackBar(content: Text('网络错误：$e')));
      }
    }
  }

  Future<void> _initAudio() async {
    final auth = context.read<AuthState>();
    try {
      await _player.setUrl(
        '${ApiConfig.baseUrl}/api/v2/interviews/${widget.interviewId}/audio',
        headers: {'Authorization': 'Bearer ${auth.token}'},
      );
      if (mounted) setState(() => _audioOk = true);
    } catch (_) {
      if (mounted) setState(() => _audioOk = false);
    }
  }

  String _fmtDur(Duration d) {
    final m = d.inMinutes.remainder(60).toString().padLeft(2, '0');
    final s = d.inSeconds.remainder(60).toString().padLeft(2, '0');
    return '$m:$s';
  }

  @override
  Widget build(BuildContext context) {
    final primary = Theme.of(context).primaryColor;
    if (_loading) {
      return Scaffold(
        appBar: AppBar(title: const Text('复盘报告'), backgroundColor: Colors.white),
        body: const Center(child: CircularProgressIndicator()),
      );
    }
    final iv = _interview;
    if (iv == null) {
      return Scaffold(
        appBar: AppBar(title: const Text('复盘报告'), backgroundColor: Colors.white),
        body: Center(child: Text(_error ?? '面试不存在')),
      );
    }

    final sections = <Widget>[];

    // 音频回放
    if (_audioOk) {
      sections.add(_card(context, '音频回放', [
        Row(
          children: [
            IconButton(
              onPressed: () {
                _player.playing ? _player.pause() : _player.play();
                setState(() {});
              },
              icon: Icon(_player.playing ? Icons.pause_circle : Icons.play_circle,
                  size: 40, color: primary),
            ),
            Expanded(
              child: Slider(
                value: _position.inMilliseconds
                    .clamp(0, _player.duration?.inMilliseconds ?? 1)
                    .toDouble(),
                max: (_player.duration?.inMilliseconds ?? 1).toDouble(),
                onChanged: (v) =>
                    _player.seek(Duration(milliseconds: v.round())),
              ),
            ),
            Text('${_fmtDur(_position)}/${_fmtDur(_player.duration ?? Duration.zero)}',
                style: const TextStyle(fontSize: 11, color: Colors.black45)),
          ],
        ),
      ]));
    }

    // 报告区
    if (_reportStatus == 'ready' && _report != null) {
      sections.add(_scoreCard(context));
      final dims = (_report!['dimensions'] as List?) ?? const [];
      if (dims.isNotEmpty) sections.add(_dimsCard(context, dims));
      final strengths = (_report!['strengths'] as List?) ?? const [];
      final improvements = (_report!['improvements'] as List?) ?? const [];
      if (strengths.isNotEmpty || improvements.isNotEmpty) {
        sections.add(_listCard(context, '做得好的地方', strengths, Colors.teal,
            Icons.thumb_up_alt_outlined));
        sections.add(_listCard(context, '可执行的改进', improvements, Colors.orange,
            Icons.build_circle_outlined));
      }
      final errors = (_report!['errors'] as List?) ?? const [];
      if (errors.isNotEmpty) sections.add(_errorsCard(context, errors));
      final ideals = (_report!['ideal_answers'] as List?) ?? const [];
      if (ideals.isNotEmpty) sections.add(_idealCard(context, ideals));
    } else if (_reportStatus == 'none') {
      sections.add(_card(context, '复盘报告', [
        Row(
          children: [
            const SizedBox(
                width: 16,
                height: 16,
                child: CircularProgressIndicator(strokeWidth: 2)),
            const SizedBox(width: 12),
            const Expanded(child: Text('报告生成中，通常 1 分钟内完成…',
                style: TextStyle(fontSize: 13))),
            TextButton(onPressed: _load, child: const Text('刷新')),
          ],
        ),
      ]));
    } else {
      sections.add(_card(context, '复盘报告', [
        Text('报告状态：$_reportStatus${_totalScore != null ? ' · 总分 $_totalScore' : ''}',
            style: const TextStyle(fontSize: 13, color: Colors.black54)),
        const SizedBox(height: 8),
        OutlinedButton(onPressed: _regen, child: const Text('重新生成')),
      ]));
    }

    // 转写回看
    if (_utterances.isNotEmpty) {
      sections.add(_transcriptCard(context));
    }
    // 参考回答记录
    if (_answers.isNotEmpty) {
      sections.add(_answersCard(context));
    }

    final startedAt = _startedAt(iv);

    return Scaffold(
      appBar: AppBar(
        title: Text((iv['title'] ?? '面试') as String,
            style: const TextStyle(fontSize: 17)),
        backgroundColor: Colors.white,
      ),
      body: ListView(
        padding: const EdgeInsets.all(12),
        children: [
          Text(
            '${DateFormat('yyyy-MM-dd HH:mm').format(startedAt)} · '
            '时长 ${((iv['duration_sec'] ?? iv['durationSec'] ?? 0) as num).round()} 秒 · 转写 ${_utterances.length} 条',
            style: const TextStyle(fontSize: 12, color: Colors.black45),
          ),
          const SizedBox(height: 12),
          ...sections,
        ],
      ),
    );
  }

  /// 兼容 epoch 秒与 ISO-8601 字符串（新版后端为 ISO）
  static DateTime _startedAt(Map<String, dynamic> iv) {
    final v = iv['started_at'] ?? iv['startedAt'];
    if (v is num) {
      return DateTime.fromMillisecondsSinceEpoch(v.toInt() * 1000);
    }
    if (v is String) {
      final t = DateTime.tryParse(v);
      if (t != null) return t.toLocal();
    }
    return DateTime.fromMillisecondsSinceEpoch(0);
  }

  Widget _card(BuildContext context, String title, List<Widget> children) {
    return Card(
      margin: const EdgeInsets.only(bottom: 12),
      child: Padding(
        padding: const EdgeInsets.all(14),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(title,
                style: const TextStyle(
                    fontSize: 15, fontWeight: FontWeight.bold)),
            const SizedBox(height: 10),
            ...children,
          ],
        ),
      ),
    );
  }

  Widget _scoreCard(BuildContext context) {
    final primary = Theme.of(context).primaryColor;
    final score = (_totalScore ?? 0).toInt();
    final color = score >= 80
        ? Colors.green
        : score >= 60
            ? Colors.orange
            : Colors.red;
    return Card(
      margin: const EdgeInsets.only(bottom: 12),
      child: Padding(
        padding: const EdgeInsets.all(20),
        child: Row(
          children: [
            Container(
              width: 84,
              height: 84,
              alignment: Alignment.center,
              decoration:
                  BoxDecoration(shape: BoxShape.circle, color: color.withOpacity(0.1)),
              child: Column(
                mainAxisSize: MainAxisSize.min,
                children: [
                  Text('$score',
                      style: TextStyle(
                          fontSize: 30,
                          fontWeight: FontWeight.bold,
                          color: color)),
                  Text('总分 / 100',
                      style: TextStyle(fontSize: 9, color: color)),
                ],
              ),
            ),
            const SizedBox(width: 20),
            Expanded(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(_gradeText(score),
                      style: const TextStyle(
                          fontSize: 16, fontWeight: FontWeight.bold)),
                  const SizedBox(height: 6),
                  const Text('基于转写内容与知识库的 5 维评估',
                      style: TextStyle(fontSize: 12, color: Colors.black45)),
                  const SizedBox(height: 6),
                  TextButton(
                      onPressed: _regen,
                      child: const Text('重新生成（消耗 1 次复盘额度）',
                          style: TextStyle(fontSize: 12))),
                ],
              ),
            ),
            Icon(Icons.verified, color: primary.withOpacity(0.5), size: 36),
          ],
        ),
      ),
    );
  }

  String _gradeText(int s) {
    if (s >= 85) return '优秀 — 可以直接拿 Offer 了';
    if (s >= 75) return '良好 — 距优秀只差临门一脚';
    if (s >= 60) return '及格 — 有明显可补强的短板';
    return '待提升 — 建议对照改进清单逐条练习';
  }

  Widget _dimsCard(BuildContext context, List dims) {
    final rows = <Widget>[];
    for (final d0 in dims) {
      final d = Map<String, dynamic>.from(d0 as Map);
      final name = '${d['name'] ?? ''}';
      final score = ((d['score'] as num?) ?? 0).toInt();
      final max = ((d['max'] as num?) ?? 1).toInt();
      final comment = '${d['comment'] ?? ''}';
      rows.add(Padding(
        padding: const EdgeInsets.only(bottom: 8),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(
              children: [
                Text(name,
                    style: const TextStyle(
                        fontSize: 13, fontWeight: FontWeight.w600)),
                const Spacer(),
                Text('$score / $max',
                    style: TextStyle(
                        fontSize: 12,
                        color: score * 2 >= max ? Colors.teal : Colors.orange)),
              ],
            ),
            const SizedBox(height: 4),
            ClipRRect(
              borderRadius: BorderRadius.circular(999),
              child: LinearProgressIndicator(
                value: max == 0 ? 0 : score / max,
                minHeight: 6,
              ),
            ),
            if (comment.isNotEmpty)
              Padding(
                padding: const EdgeInsets.only(top: 3),
                child: Text(comment,
                    style: const TextStyle(
                        fontSize: 11.5, color: Colors.black45)),
              ),
          ],
        ),
      ));
    }
    return _card(context, '五维评分', rows);
  }

  Widget _listCard(BuildContext context, String title, List items, Color color,
      IconData icon) {
    return _card(
        context,
        title,
        items
            .map((e) => Padding(
                  padding: const EdgeInsets.only(bottom: 6),
                  child: Row(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Icon(icon, size: 15, color: color),
                      const SizedBox(width: 6),
                      Expanded(
                          child: Text('$e',
                              style: const TextStyle(
                                  fontSize: 13.5, height: 1.5))),
                    ],
                  ),
                ))
            .toList());
  }

  Widget _errorsCard(BuildContext context, List errors) {
    final primary = Theme.of(context).primaryColor;
    return _card(
        context,
        '错误点（共 ${errors.length} 处）',
        errors.map((e0) {
          final e = Map<String, dynamic>.from(e0 as Map);
          return Container(
            margin: const EdgeInsets.only(bottom: 10),
            padding: const EdgeInsets.all(10),
            decoration: BoxDecoration(
              color: Colors.red.shade50,
              borderRadius: BorderRadius.circular(8),
            ),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text('“${e['quote'] ?? ''}”',
                    style: TextStyle(
                        fontSize: 12.5,
                        fontStyle: FontStyle.italic,
                        color: Colors.red.shade700)),
                const SizedBox(height: 6),
                Text('问题：${e['problem'] ?? ''}',
                    style: const TextStyle(fontSize: 13, height: 1.45)),
                const SizedBox(height: 4),
                Text('应说：${e['correction'] ?? ''}',
                    style: TextStyle(
                        fontSize: 13,
                        height: 1.45,
                        color: primary,
                        fontWeight: FontWeight.w600)),
              ],
            ),
          );
        }).toList());
  }

  Widget _idealCard(BuildContext context, List ideals) {
    final rows = <Widget>[];
    var n = 0;
    for (final i0 in ideals) {
      n++;
      final i = Map<String, dynamic>.from(i0 as Map);
      final refs = (i['kb_refs'] as List?) ?? const [];
      rows.add(Padding(
        padding: const EdgeInsets.only(bottom: 10),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text('Q$n：${i['question'] ?? ''}',
                style: const TextStyle(
                    fontSize: 13, fontWeight: FontWeight.w600)),
            const SizedBox(height: 4),
            Text('${i['ideal_answer'] ?? ''}',
                style: const TextStyle(fontSize: 13, height: 1.55)),
            if (refs.isNotEmpty)
              Text('来源：${refs.join('、')}',
                  style: const TextStyle(fontSize: 11, color: Colors.black38)),
          ],
        ),
      ));
    }
    return _card(context, '理想回答', rows);
  }

  Widget _transcriptCard(BuildContext context) {
    return _card(
        context,
        '整场转写（点击复制）',
        _utterances.map((u) {
          final speaker = (u['speaker'] ?? '') as String;
          final who = speaker == 'interviewer'
              ? '面试官'
              : speaker == 'me'
                  ? '我'
                  : '?';
          final ms = ((u['start_ms'] as num?) ?? 0).toInt();
          final mm = (ms ~/ 60000).toString().padLeft(2, '0');
          final ss = ((ms ~/ 1000) % 60).toString().padLeft(2, '0');
          return Padding(
            padding: const EdgeInsets.only(bottom: 6),
            child: SelectableText.rich(
              TextSpan(
                style: const TextStyle(fontSize: 13, height: 1.5),
                children: [
                  TextSpan(
                      text: '[$mm:$ss][$who] ',
                      style: TextStyle(
                          fontSize: 11,
                          color: speaker == 'interviewer'
                              ? Colors.indigo
                              : Colors.teal)),
                  TextSpan(text: '${u['text'] ?? ''}'),
                ],
              ),
            ),
          );
        }).toList());
  }

  Widget _answersCard(BuildContext context) {
    final primary = Theme.of(context).primaryColor;
    return _card(
        context,
        'AI 参考回答记录（${_answers.length} 条）',
        _answers.map((a) {
          return Container(
            margin: const EdgeInsets.only(bottom: 10),
            padding: const EdgeInsets.all(10),
            decoration: BoxDecoration(
              color: primary.withOpacity(0.04),
              borderRadius: BorderRadius.circular(8),
            ),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text('${a['question_text'] ?? ''}',
                    style: const TextStyle(
                        fontSize: 13, fontWeight: FontWeight.w600)),
                const SizedBox(height: 4),
                SelectableText('${a['answer_text'] ?? ''}',
                    style: const TextStyle(fontSize: 13, height: 1.55)),
              ],
            ),
          );
        }).toList());
  }
}
