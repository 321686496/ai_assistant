/// 面试实时 WebSocket 封装：
/// - JSON 控制消息 + 二进制 PCM 帧（服务端按裸字节处理）
/// - 断线指数退避重连（500ms 起、8s 封顶）+ attach 续传（服务端保活 30s）
import 'dart:async';
import 'dart:convert';
import 'dart:typed_data';

import 'package:web_socket_channel/web_socket_channel.dart';

import 'config.dart';

class InterviewWS {
  InterviewWS({required this.token, required this.onDown});

  final String token;
  final void Function(Map<String, dynamic> msg) onDown;

  WebSocketChannel? _ws;
  final List<Uint8List> _audioQueue = [];
  int lastSeq = 0;
  int _retry = 0;
  bool _open = false;
  bool _closedByUser = false;
  Timer? _pingTimer;
  Timer? _reconnectTimer;
  String? interviewId;

  /// 首次连接就绪后发送的消息（start）；重连后自动改为 attach
  Map<String, dynamic>? initialMessage;

  void connect() {
    _reconnectTimer?.cancel();
    _open = false;
    final ws = WebSocketChannel.connect(Uri.parse(ApiConfig.wsUrl(token)));
    _ws = ws;
    ws.stream.listen(
      (data) {
        if (data is String) {
          try {
            handle(jsonDecode(data) as Map<String, dynamic>);
          } catch (_) {
            // 忽略无法解析的下行
          }
        }
      },
      onDone: _onClosed,
      onError: (Object e) => _onClosed(),
    );
    ws.ready.then((_) {
      _open = true;
      _retry = 0;
      if (interviewId != null) {
        // 断线重连：续传补齐
        send({
          'type': 'attach',
          'interview_id': interviewId,
          'last_utterance_seq': lastSeq,
        });
      } else if (initialMessage != null) {
        send(initialMessage!);
      }
      _pingTimer?.cancel();
      _pingTimer =
          Timer.periodic(const Duration(seconds: 10), (_) => send({'type': 'ping'}));
      // 冲断线期间积压的音频
      final q = List<Uint8List>.from(_audioQueue);
      _audioQueue.clear();
      for (final b in q) {
        sendAudio(b);
      }
    }).catchError((Object e) {
      _onClosed();
    });
  }

  void handle(Map<String, dynamic> msg) {
    switch (msg['type']) {
      case 'session_started':
        interviewId = msg['interview_id'] as String?;
        break;
      case 'utterance':
        lastSeq = ((msg['seq'] as num?) ?? 0).toInt();
        break;
    }
    onDown(msg);
  }

  void send(Map<String, dynamic> obj) {
    if (_open) _ws?.sink.add(jsonEncode(obj));
  }

  void sendAudio(Uint8List bytes) {
    if (_open) {
      _ws?.sink.add(bytes);
    } else if (_audioQueue.length < 600) {
      _audioQueue.add(bytes); // 断线缓冲约 60 秒（100ms/帧）
    }
  }

  void _onClosed() {
    _open = false;
    _pingTimer?.cancel();
    if (_closedByUser) return;
    final delayMs = (500 * (1 << _retry++)).clamp(500, 8000).toInt();
    _reconnectTimer = Timer(Duration(milliseconds: delayMs), () {
      if (!_closedByUser) connect();
    });
  }

  /// 用户主动结束：发 stop，留 800ms 等 stopped 消息，然后彻底关闭
  Future<void> stop() async {
    send({'type': 'stop'});
    _closedByUser = true;
    await Future<void>.delayed(const Duration(milliseconds: 800));
    dispose();
  }

  void dispose() {
    _closedByUser = true;
    _open = false;
    _pingTimer?.cancel();
    _reconnectTimer?.cancel();
    try {
      _ws?.sink.close();
    } catch (_) {}
    _ws = null;
  }
}
