/// 全局状态：登录态（AuthState）+ 实时会话（LiveState）
import 'package:flutter/foundation.dart';
import 'package:flutter_secure_storage/flutter_secure_storage.dart';

import '../core/api.dart';
import '../core/interview_ws.dart';

class UserProfile {
  UserProfile.fromJson(Map<String, dynamic> j)
      : id = (j['id'] ?? '') as String,
        email = (j['email'] ?? '') as String,
        nickname = (j['nickname'] ?? '') as String,
        plan = (j['plan'] ?? 'free') as String,
        planExpiresAt = _parseTime(j['plan_expires_at'] ?? j['planExpiresAt']),
        quotaMinutes =
            ((j['quota_minutes'] ?? j['quotaMinutes'] as num?) ?? 0).toInt(),
        reportCredits =
            ((j['report_credits'] ?? j['reportCredits'] as num?) ?? 0).toInt(),
        resumeParseCredits =
            ((j['resume_parse_credits'] ?? j['resumeParseCredits'] as num?) ??
                    0)
                .toInt(),
        isAdmin = (j['is_admin'] ?? j['admin'] ?? false) as bool;

  final String id;
  final String email;
  final String nickname;
  final String plan;
  final double? planExpiresAt;
  final int quotaMinutes;
  final int reportCredits;

  /// 简历解析次数独立于复盘次数
  final int resumeParseCredits;
  final bool isAdmin;

  /// 新版后端返回 ISO-8601 字符串，旧接口为 epoch 秒
  static double? _parseTime(dynamic v) {
    if (v == null) return null;
    if (v is num) return v.toDouble();
    if (v is String && v.isNotEmpty) {
      final t = DateTime.tryParse(v);
      if (t != null) {
        return t.millisecondsSinceEpoch / 1000;
      }
    }
    return null;
  }

  String get planName =>
      const {
        'free': '免费版',
        'pro': '专业版',
        'max': '旗舰版',
        'team': '团队版',
        'pro_monthly': '专业版（月付）',
        'pro_yearly': '专业版（年付）',
      }[plan] ??
      plan;

  String get planExpiryText {
    if (planExpiresAt == null) return '';
    final t =
        DateTime.fromMillisecondsSinceEpoch((planExpiresAt! * 1000).round());
    return '${t.year}-${_pad(t.month)}-${_pad(t.day)}';
  }

  static String _pad(int n) => n.toString().padLeft(2, '0');
}

class AuthState extends ChangeNotifier {
  final _storage = const FlutterSecureStorage();

  String? token;
  UserProfile? user;
  bool ready = false;

  ApiClient get api => ApiClient(token);

  Future<void> load() async {
    try {
      token = await _storage.read(key: 'token');
      if (token != null) await refresh(silent: true);
    } catch (_) {
      // 本地读取失败不阻塞启动
    }
    ready = true;
    notifyListeners();
  }

  /// 返回错误信息；null 表示成功
  Future<String?> login(String email, String password) async {
    try {
      final data = await ApiClient(null).post('/api/v2/auth/login',
          body: {'email': email, 'password': password});
      await _save(data);
      return null;
    } on ApiException catch (e) {
      return e.message;
    } catch (e) {
      return '登录失败：$e';
    }
  }

  /// 返回错误信息；null 表示成功
  Future<String?> register(
      String email, String password, String nickname) async {
    try {
      final data = await ApiClient(null).post('/api/v2/auth/register',
          body: {'email': email, 'password': password, 'nickname': nickname});
      await _save(data);
      return null;
    } on ApiException catch (e) {
      return e.message;
    } catch (e) {
      return '注册失败：$e';
    }
  }

  Future<void> refresh({bool silent = false}) async {
    try {
      final data = await api.get('/api/v2/auth/me');
      if (data is Map) {
        user = UserProfile.fromJson(Map<String, dynamic>.from(data));
        notifyListeners();
      }
    } on ApiException catch (e) {
      if (e.status == 401) {
        // token 失效：清空本地登录态
        token = null;
        user = null;
        try {
          await _storage.delete(key: 'token');
        } catch (_) {}
        notifyListeners();
      }
    } catch (_) {
      // 网络抖动静默保留旧数据
    }
  }

  Future<void> _save(dynamic data) async {
    if (data is! Map) return;
    // 新版登录响应字段为 accessToken
    token = (data['token'] ?? data['accessToken']) as String?;
    final u = data['user'];
    if (u is Map) {
      user = UserProfile.fromJson(Map<String, dynamic>.from(u));
    }
    try {
      await _storage.write(key: 'token', value: token);
    } catch (_) {}
    notifyListeners();
  }

  Future<void> logout() async {
    token = null;
    user = null;
    try {
      await _storage.delete(key: 'token');
    } catch (_) {}
    notifyListeners();
  }
}

/// 一句转写
class TranscriptUtterance {
  TranscriptUtterance({
    required this.id,
    required this.seq,
    required this.text,
    required this.startMs,
    required this.endMs,
    required this.speaker,
  });

  final String id;
  final int seq;
  final int startMs;
  final int endMs;
  String text;
  String speaker;
}

/// 一条流式参考回答
class LiveAnswer {
  LiveAnswer({required this.id, required this.questionText});

  final String id;
  final String questionText;
  String text = '';
  List<dynamic> ragRefs = [];
  bool done = false;
}

enum LiveStatus { idle, connecting, recording, ended }

class LiveState extends ChangeNotifier {
  LiveStatus status = LiveStatus.idle;
  String title = '';
  String? interviewId;
  bool asrReady = false;
  bool paused = false;
  String partial = '';
  final List<TranscriptUtterance> utterances = [];
  final List<LiveAnswer> answers = [];
  String? error; // 致命错误（配额不足/会话失效），弹窗后结束
  String? transientInfo; // 瞬时提示（识别异常/判定失败）
  int startedAtMs = 0;

  InterviewWS? _ws;

  bool get canControl => status == LiveStatus.recording;

  Future<void> begin(AuthState auth, {required String title}) async {
    this.title = title;
    status = LiveStatus.connecting;
    error = null;
    transientInfo = null;
    utterances.clear();
    answers.clear();
    startedAtMs = DateTime.now().millisecondsSinceEpoch;
    notifyListeners();
    final ws = InterviewWS(token: auth.token!, onDown: _onDown);
    ws.initialMessage = {'type': 'start', 'title': title};
    _ws = ws;
    ws.connect();
  }

  void _onDown(Map<String, dynamic> msg) {
    switch (msg['type']) {
      case 'session_started':
        interviewId = msg['interview_id'] as String?;
        asrReady = msg['asr_ready'] == true;
        status = LiveStatus.recording;
        break;
      case 'asr_partial':
        partial = (msg['text'] ?? '') as String;
        break;
      case 'utterance':
        _upsertUtterance(msg);
        partial = '';
        break;
      case 'answer_start':
        answers.add(LiveAnswer(
          id: (msg['answer_id'] ?? '') as String,
          questionText: (msg['question_text'] ?? '') as String,
        ));
        break;
      case 'answer_delta':
        final a = _answer(msg['answer_id']);
        if (a != null) a.text += (msg['delta'] ?? '') as String;
        break;
      case 'answer_done':
        final a = _answer(msg['answer_id']);
        if (a != null) {
          a.text = (msg['answer_text'] ?? '') as String;
          a.ragRefs = (msg['rag_refs'] as List?) ?? const [];
          a.done = true;
        }
        break;
      case 'judge_failed':
        transientInfo = 'AI 暂时无法判断是否提问，可点击「立即出答」';
        break;
      case 'stopped':
        status = LiveStatus.ended;
        break;
      case 'error':
        final code = (msg['code'] ?? '') as String;
        final message = (msg['message'] ?? '未知错误') as String;
        if (code == 'quota_exhausted' ||
            code == 'insufficient_credits' ||
            code == 'session_gone' ||
            code == 'session_not_found' ||
            code == 'unauthorized') {
          error = message;
        } else if (code == 'asr_failed') {
          transientInfo = '语音识别服务异常：$message';
        } else {
          transientInfo = message;
        }
        break;
      default:
        break;
    }
    notifyListeners();
  }

  void _upsertUtterance(Map<String, dynamic> msg) {
    final id = (msg['utterance_id'] ?? '') as String;
    final text = (msg['text'] ?? '') as String;
    TranscriptUtterance? existing;
    for (final u in utterances) {
      if (u.id == id) {
        existing = u;
        break;
      }
    }
    if (existing != null) {
      existing.text = text;
      existing.speaker = (msg['speaker'] ?? existing.speaker) as String;
    } else {
      utterances.add(TranscriptUtterance(
        id: id,
        seq: ((msg['seq'] as num?) ?? 0).toInt(),
        text: text,
        startMs: ((msg['start_ms'] as num?) ?? 0).toInt(),
        endMs: ((msg['end_ms'] as num?) ?? 0).toInt(),
        speaker: (msg['speaker'] ?? 'unknown') as String,
      ));
    }
  }

  LiveAnswer? _answer(dynamic id) {
    for (final a in answers) {
      if (a.id == id) return a;
    }
    return null;
  }

  void onPcm(Uint8List bytes) => _ws?.sendAudio(bytes);

  void askNow() => _ws?.send({'type': 'ask_now'});

  void toggleSpeaker(TranscriptUtterance u) {
    final to = u.speaker == 'interviewer' ? 'me' : 'interviewer';
    u.speaker = to;
    _ws?.send({
      'type': 'mark_speaker',
      'utterance_ids': [u.id],
      'speaker': to,
    });
    notifyListeners();
  }

  void pause() {
    _ws?.send({'type': 'pause'});
    paused = true;
    notifyListeners();
  }

  void resume() {
    _ws?.send({'type': 'resume'});
    paused = false;
    notifyListeners();
  }

  Future<void> end() async {
    await _ws?.stop();
    status = LiveStatus.ended;
    notifyListeners();
  }

  void clearTransient() {
    transientInfo = null;
    notifyListeners();
  }

  @override
  void dispose() {
    _ws?.dispose();
    super.dispose();
  }
}
