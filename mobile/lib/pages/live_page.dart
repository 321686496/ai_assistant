/// 实时面试页：录音 → WS → 转写流 + 流式参考回答
import 'dart:async';
import 'dart:typed_data';

import 'package:flutter/material.dart';
import 'package:permission_handler/permission_handler.dart';
import 'package:provider/provider.dart';

import '../services/recorder.dart';
import '../state/app_state.dart';

class LivePage extends StatefulWidget {
  const LivePage({super.key, required this.title});

  final String title;

  @override
  State<LivePage> createState() => _LivePageState();
}

class _LivePageState extends State<LivePage> {
  final LiveState _live = LiveState();
  Recorder? _recorder;
  Timer? _ticker;
  int _elapsedSec = 0;
  bool _micDenied = false;
  bool _ending = false;
  bool _fatalShown = false;
  String? _recError;
  final ScrollController _scroll = ScrollController();

  @override
  void initState() {
    super.initState();
    _live.addListener(_onLiveChanged);
    _start();
  }

  Future<void> _start() async {
    final auth = context.read<AuthState>();
    // 麦克风必须授权；通知权限（Android 13+）尽量授权，失败不阻塞
    final mic = await Permission.microphone.request();
    if (!mounted) return;
    if (!mic.isGranted) {
      setState(() => _micDenied = true);
      return;
    }
    await Permission.notification.request();
    if (!mounted) return;

    await _live.begin(auth, title: widget.title);
    final rec = Recorder(
      onPcm: (Uint8List pcm) => _live.onPcm(pcm),
      onError: (m) {
        if (mounted) setState(() => _recError = m);
      },
    );
    _recorder = rec;
    final err = await rec.start();
    if (!mounted) return;
    if (err != null) setState(() => _recError = err);
    _ticker = Timer.periodic(const Duration(seconds: 1), (_) {
      if (mounted) setState(() => _elapsedSec += 1);
    });
  }

  void _onLiveChanged() {
    if (!mounted) return;
    if (_live.error != null && !_fatalShown) {
      _fatalShown = true;
      _showFatal(_live.error!);
      return;
    }
    if (_live.status == LiveStatus.ended && !_fatalShown && !_ending) {
      // 服务端主动结束（如保活超时收尾）
      _fatalShown = true;
      _showFatal('面试会话已结束');
    }
    // 新内容时滚到底部
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (_scroll.hasClients) {
        _scroll.jumpTo(_scroll.position.maxScrollExtent);
      }
    });
  }

  Future<void> _showFatal(String message) async {
    await showDialog<void>(
      context: context,
      barrierDismissible: false,
      builder: (ctx) => AlertDialog(
        title: const Text('无法继续'),
        content: Text(message),
        actions: [
          FilledButton(
            onPressed: () => Navigator.pop(ctx),
            child: const Text('返回'),
          ),
        ],
      ),
    );
    _teardown();
    if (mounted) Navigator.of(context).pop();
  }

  Future<void> _end() async {
    final ok = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: const Text('结束面试？'),
        content: const Text('结束后将自动生成本场复盘评分报告。'),
        actions: [
          TextButton(
              onPressed: () => Navigator.pop(ctx, false),
              child: const Text('继续录音')),
          FilledButton(
              onPressed: () => Navigator.pop(ctx, true),
              child: const Text('结束面试')),
        ],
      ),
    );
    if (ok != true || !mounted) return;
    setState(() => _ending = true);
    _ticker?.cancel();
    await _recorder?.stop();
    await _live.end();
    if (!mounted) return;
    context.read<AuthState>().refresh();
    await showDialog<void>(
      context: context,
      barrierDismissible: false,
      builder: (ctx) => AlertDialog(
        title: const Text('面试已结束'),
        content: const Text('复盘报告正在后台生成，稍后可在「历史」中查看评分结果。'),
        actions: [
          FilledButton(
              onPressed: () => Navigator.pop(ctx), child: const Text('返回')),
        ],
      ),
    );
    if (mounted) Navigator.of(context).pop();
  }

  Future<void> _teardown() async {
    _ticker?.cancel();
    await _recorder?.stop();
    await _live.end();
  }

  @override
  void dispose() {
    _ticker?.cancel();
    _recorder?.stop();
    _live.dispose();
    _scroll.dispose();
    super.dispose();
  }

  String get _elapsedText {
    final m = (_elapsedSec / 60).floor().toString().padLeft(2, '0');
    final s = (_elapsedSec % 60).toString().padLeft(2, '0');
    return '$m:$s';
  }

  String _bannerText() {
    if (_recError != null) return '录音错误：$_recError';
    if (_live.status == LiveStatus.connecting) return '正在连接服务…';
    if (!_live.asrReady) return '正在启动语音识别…';
    if (_live.paused) return '已暂停，点击「继续」恢复录音';
    return '录音中（熄屏可继续）';
  }

  Color _bannerColor() {
    if (_recError != null) return Colors.red.shade50;
    if (_live.status != LiveStatus.recording || !_live.asrReady) {
      return Colors.orange.shade50;
    }
    if (_live.paused) return Colors.blueGrey.shade50;
    return Colors.green.shade50;
  }

  Color _bannerTextColor() {
    if (_recError != null) return Colors.red;
    if (_live.status != LiveStatus.recording || !_live.asrReady) {
      return Colors.orange.shade900;
    }
    if (_live.paused) return Colors.blueGrey;
    return Colors.green.shade800;
  }

  @override
  Widget build(BuildContext context) {
    if (_micDenied) {
      return Scaffold(
        appBar: AppBar(title: Text(widget.title), backgroundColor: Colors.white),
        body: Center(
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: const [
              Icon(Icons.mic_off, size: 56, color: Colors.red),
              SizedBox(height: 12),
              Text('需要麦克风权限才能开始面试'),
              SizedBox(height: 12),
              TextButton(
                onPressed: openAppSettings,
                child: Text('去系统设置授权'),
              ),
            ],
          ),
        ),
      );
    }

    final primary = Theme.of(context).primaryColor;
    return WillPopScope(
      onWillPop: () async {
        if (_ending || _fatalShown) return true;
        await showDialog<void>(
          context: context,
          builder: (ctx) => AlertDialog(
            title: const Text('退出页面？'),
            content: const Text('退出不会结束面试，服务端仍会继续录音约 30 秒。建议点击「结束面试」正常收尾。'),
            actions: [
              TextButton(
                  onPressed: () => Navigator.pop(ctx), child: const Text('取消')),
              TextButton(
                  onPressed: () {
                    Navigator.pop(ctx);
                    Navigator.of(context).pop();
                  },
                  child: const Text('退出')),
            ],
          ),
        );
        return false;
      },
      child: Scaffold(
        appBar: AppBar(
          title: Text(widget.title, style: const TextStyle(fontSize: 17)),
          backgroundColor: Colors.white,
          actions: [
            Padding(
              padding: const EdgeInsets.only(right: 16),
              child: Center(
                child: Text(_elapsedText,
                    style: const TextStyle(
                        fontSize: 16,
                        fontWeight: FontWeight.bold,
                        fontFeatures: [])),
              ),
            ),
          ],
        ),
        body: AnimatedBuilder(
          animation: _live,
          builder: (context, _) {
            final live = _live;
            return Column(
              children: [
                // 状态条
                Container(
                  width: double.infinity,
                  color: _bannerColor(),
                  padding:
                      const EdgeInsets.symmetric(horizontal: 16, vertical: 8),
                  child: Text(_bannerText(),
                      style: TextStyle(
                          fontSize: 12.5, color: _bannerTextColor())),
                ),
                if (live.transientInfo != null)
                  Material(
                    color: Colors.amber.shade50,
                    child: ListTile(
                      dense: true,
                      leading: const Icon(Icons.info_outline,
                          color: Colors.orange, size: 18),
                      title: Text(live.transientInfo!,
                          style:
                              const TextStyle(fontSize: 12.5, color: Colors.black87)),
                      trailing: IconButton(
                        icon: const Icon(Icons.close, size: 16),
                        onPressed: live.clearTransient,
                      ),
                    ),
                  ),
                // 转写 + 回答流
                Expanded(
                  child: ListView(
                    controller: _scroll,
                    padding: const EdgeInsets.all(12),
                    children: [
                      if (live.utterances.isEmpty &&
                          live.answers.isEmpty &&
                          live.partial.isEmpty)
                        const Padding(
                          padding: EdgeInsets.only(top: 60),
                          child: Center(
                            child: Text('开始说话后，这里会实时出现转写与参考回答',
                                style: TextStyle(color: Colors.black38)),
                          ),
                        ),
                      for (final u in live.utterances) _UtterTile(u: u, onToggle: () => live.toggleSpeaker(u)),
                      if (live.partial.isNotEmpty)
                        Padding(
                          padding: const EdgeInsets.symmetric(vertical: 4),
                          child: Text(
                            live.partial,
                            style: const TextStyle(
                                color: Colors.black38,
                                fontSize: 13,
                                fontStyle: FontStyle.italic),
                          ),
                        ),
                      for (final a in live.answers) _AnswerCard(a: a),
                      const SizedBox(height: 8),
                    ],
                  ),
                ),
                // 底部操作栏
                SafeArea(
                  child: Container(
                    color: Colors.white,
                    padding: const EdgeInsets.fromLTRB(12, 6, 12, 6),
                    child: Row(
                      mainAxisAlignment: MainAxisAlignment.spaceEvenly,
                      children: [
                        TextButton.icon(
                          onPressed: live.canControl && !live.paused && !_ending
                              ? live.askNow
                              : null,
                          icon: Icon(Icons.bolt, color: primary, size: 20),
                          label: const Text('立即出答',
                              style: TextStyle(fontSize: 13)),
                        ),
                        TextButton.icon(
                          onPressed: live.canControl && !_ending
                              ? (live.paused ? live.resume : live.pause)
                              : null,
                          icon: Icon(
                            live.paused ? Icons.play_arrow : Icons.pause,
                            size: 20,
                            color: Colors.blueGrey,
                          ),
                          label: Text(live.paused ? '继续' : '暂停',
                              style: const TextStyle(fontSize: 13)),
                        ),
                        FilledButton.icon(
                          onPressed: _ending ? null : _end,
                          style: FilledButton.styleFrom(
                            backgroundColor: Colors.red,
                            padding: const EdgeInsets.symmetric(
                                horizontal: 20, vertical: 10),
                          ),
                          icon: _ending
                              ? const SizedBox(
                                  width: 14,
                                  height: 14,
                                  child: CircularProgressIndicator(
                                      strokeWidth: 2, color: Colors.white))
                              : const Icon(Icons.stop, size: 20),
                          label: Text(_ending ? '结束中…' : '结束面试',
                              style: const TextStyle(fontSize: 13)),
                        ),
                      ],
                    ),
                  ),
                ),
              ],
            );
          },
        ),
      ),
    );
  }
}

class _UtterTile extends StatelessWidget {
  const _UtterTile({required this.u, required this.onToggle});

  final TranscriptUtterance u;
  final VoidCallback onToggle;

  @override
  Widget build(BuildContext context) {
    final isInterviewer = u.speaker == 'interviewer';
    final isMe = u.speaker == 'me';
    final color = isInterviewer
        ? Colors.indigo
        : isMe
            ? Colors.teal
            : Colors.grey;
    final label = isInterviewer ? '面试官' : (isMe ? '我' : '未识别');
    final mm = (u.startMs ~/ 60000).toString().padLeft(2, '0');
    final ss = ((u.startMs ~/ 1000) % 60).toString().padLeft(2, '0');
    return Card(
      margin: const EdgeInsets.symmetric(vertical: 3),
      child: ListTile(
        dense: true,
        onTap: onToggle,
        title: Text(u.text, style: const TextStyle(fontSize: 14)),
        subtitle: Text('$mm:$ss · 点击切换说话人',
            style: const TextStyle(fontSize: 10.5, color: Colors.black38)),
        trailing: Container(
          padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 3),
          decoration: BoxDecoration(
            color: color.withOpacity(0.1),
            borderRadius: BorderRadius.circular(999),
          ),
          child: Text(label,
              style: TextStyle(fontSize: 11, color: color)),
        ),
      ),
    );
  }
}

class _AnswerCard extends StatelessWidget {
  const _AnswerCard({required this.a});

  final LiveAnswer a;

  @override
  Widget build(BuildContext context) {
    final primary = Theme.of(context).primaryColor;
    return Card(
      margin: const EdgeInsets.symmetric(vertical: 4),
      color: primary.withOpacity(0.04),
      child: Padding(
        padding: const EdgeInsets.all(12),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(
              children: [
                Icon(Icons.auto_awesome, size: 15, color: primary),
                const SizedBox(width: 4),
                Text('参考回答',
                    style: TextStyle(
                        fontSize: 12,
                        fontWeight: FontWeight.bold,
                        color: primary)),
                const SizedBox(width: 8),
                if (!a.done)
                  const SizedBox(
                    width: 11,
                    height: 11,
                    child: CircularProgressIndicator(strokeWidth: 1.6),
                  ),
              ],
            ),
            if (a.questionText.isNotEmpty) ...[
              const SizedBox(height: 6),
              Text(a.questionText,
                  style: const TextStyle(
                      fontSize: 13.5, fontWeight: FontWeight.w600)),
            ],
            const SizedBox(height: 6),
            SelectableText(
              a.text.isEmpty ? '正在生成…' : a.text,
              style: const TextStyle(fontSize: 14, height: 1.55),
            ),
            if (a.ragRefs.isNotEmpty)
              Padding(
                padding: const EdgeInsets.only(top: 6),
                child: Text('知识库依据 ${a.ragRefs.length} 条',
                    style:
                        const TextStyle(fontSize: 11, color: Colors.black38)),
              ),
          ],
        ),
      ),
    );
  }
}
