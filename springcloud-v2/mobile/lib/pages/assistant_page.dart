/// 问 AI（全局智能体精简版）：会话列表 + 对话 + 工具调用摘要展开 + 高危动作确认
/// 后端定稿合同：
/// - GET/POST /api/v2/ai/assistant/sessions → SessionView{id,title,createdAt,updatedAt}
/// - GET /sessions/{id}/messages → MessageView{id,role,content,toolCalls,createdAt}
/// - POST /sessions/{id}/messages {requestId,content} → {session,userMessage,assistantMessage}
/// - POST /sessions/{id}/actions/{actionId}/confirm（无 body）→ {actionId,status,toolName,result,error}
/// - toolCalls = {rounds, calls:[{seq,name,arguments,ok,summary,durationMs,pendingActionId,preview}]}
/// create_mock_interview 首轮返回非空 pendingActionId，本页渲染确认卡片并调用 confirm 端点；
/// confirm 失败（额度不足/远程错误）仍为 HTTP 200，按 status/result.ok 内联展示。
import 'package:flutter/material.dart';
import 'package:provider/provider.dart';

import '../core/api.dart';
import '../core/career_ui.dart';
import '../state/app_state.dart';

class AssistantPage extends StatefulWidget {
  const AssistantPage({super.key});

  @override
  State<AssistantPage> createState() => _AssistantPageState();
}

class _AssistantPageState extends State<AssistantPage> {
  List<Map<String, dynamic>> _sessions = [];
  String? _sessionId;
  List<Map<String, dynamic>> _messages = [];
  bool _loadingSessions = true;
  bool _loadingMessages = false;
  bool _sending = false;
  String? _error;

  /// 已确认动作结果：actionId → ActionConfirmView（本地记忆，重进页面后由后端 409 兜底）
  final Map<String, Map<String, dynamic>> _confirmResults = {};
  final TextEditingController _inputController = TextEditingController();
  final ScrollController _scrollController = ScrollController();

  @override
  void initState() {
    super.initState();
    _loadSessions();
  }

  @override
  void dispose() {
    _inputController.dispose();
    _scrollController.dispose();
    super.dispose();
  }

  /// 会话列表：GET /api/v2/ai/assistant/sessions → [SessionView]
  Future<void> _loadSessions() async {
    setState(() => _loadingSessions = true);
    final api = context.read<AuthState>().api;
    try {
      final data = await api.get('/api/v2/ai/assistant/sessions');
      _sessions = (data as List)
          .map((e) => Map<String, dynamic>.from(e as Map))
          .toList();
      _error = null;
    } on ApiException catch (e) {
      _error = e.message;
    } catch (e) {
      _error = '加载会话失败：$e';
    }
    if (!mounted) return;
    setState(() => _loadingSessions = false);
    if (_sessionId == null && _sessions.isNotEmpty) {
      await _openSession('${_sessions.first['id']}');
    }
  }

  /// 新建会话：POST /api/v2/ai/assistant/sessions → SessionView
  Future<void> _newSession() async {
    final messenger = ScaffoldMessenger.of(context);
    final api = context.read<AuthState>().api;
    try {
      final data = await api.post('/api/v2/ai/assistant/sessions');
      if (data is Map && mounted) {
        final session = Map<String, dynamic>.from(data);
        setState(() {
          _upsertSession(session);
          _error = null;
        });
        await _openSession('${session['id']}');
      }
    } on ApiException catch (e) {
      messenger.showSnackBar(SnackBar(content: Text(e.message)));
    } catch (e) {
      messenger.showSnackBar(SnackBar(content: Text('创建失败：$e')));
    }
  }

  /// 会话置顶（发送消息后后端 autoTitle/touch 会更新标题与 updatedAt）
  void _upsertSession(Map<String, dynamic> session) {
    final id = '${session['id']}';
    _sessions.removeWhere((s) => '${s['id']}' == id);
    _sessions.insert(0, session);
  }

  /// 历史：GET /sessions/{id}/messages → [MessageView]
  Future<void> _openSession(String sessionId) async {
    setState(() {
      _sessionId = sessionId;
      _loadingMessages = true;
      _error = null;
    });
    final api = context.read<AuthState>().api;
    try {
      final data = await api
          .get('/api/v2/ai/assistant/sessions/$sessionId/messages');
      if (!mounted || _sessionId != sessionId) return;
      setState(() {
        _messages = (data as List)
            .map((e) =>
                _normalizeMessage(Map<String, dynamic>.from(e as Map)))
            .toList();
        _loadingMessages = false;
      });
      _scrollToBottom();
    } on ApiException catch (e) {
      if (!mounted || _sessionId != sessionId) return;
      setState(() {
        _error = e.message;
        _loadingMessages = false;
      });
    } catch (e) {
      if (!mounted || _sessionId != sessionId) return;
      setState(() {
        _error = '加载消息失败：$e';
        _loadingMessages = false;
      });
    }
  }

  /// 发消息：POST /sessions/{id}/messages {requestId,content}
  /// 定稿响应 SendMessageView{session,userMessage,assistantMessage(可空)}；
  /// 同时宽容旧形状：List 视为全量消息、缺 userMessage 的 Map 视为单条助手消息
  Future<void> _send() async {
    final text = _inputController.text.trim();
    if (text.isEmpty || _sessionId == null || _sending) return;
    final messenger = ScaffoldMessenger.of(context);
    final api = context.read<AuthState>().api;
    final sessionId = _sessionId!;
    _inputController.clear();
    // 乐观插入用户消息；响应回来后用后端 userMessage/assistantMessage 覆盖本地
    setState(() {
      _sending = true;
      _messages.add(_normalizeMessage({
        'id': 'local-${DateTime.now().millisecondsSinceEpoch}',
        'role': 'user',
        'content': text,
      }));
    });
    _scrollToBottom();
    try {
      final data = await api.post(
          '/api/v2/ai/assistant/sessions/$sessionId/messages',
          body: {
            'requestId': 'm${DateTime.now().millisecondsSinceEpoch}',
            'content': text,
          });
      if (!mounted) return;
      setState(() {
        if (data is List) {
          _messages = data
              .map((e) =>
                  _normalizeMessage(Map<String, dynamic>.from(e as Map)))
              .toList();
        } else if (data is Map) {
          final result = Map<String, dynamic>.from(data);
          final session = result['session'];
          if (session is Map) {
            _upsertSession(Map<String, dynamic>.from(session));
          }
          final userMessage = result['userMessage'];
          if (userMessage is Map) {
            _messages.removeWhere((m) => '${m['id']}'.startsWith('local-'));
            _messages.add(
                _normalizeMessage(Map<String, dynamic>.from(userMessage)));
            final assistantMessage = result['assistantMessage'];
            if (assistantMessage is Map) {
              _messages.add(_normalizeMessage(
                  Map<String, dynamic>.from(assistantMessage)));
            }
          } else {
            _messages.add(_normalizeMessage(result));
          }
        }
      });
      _scrollToBottom();
    } on ApiException catch (e) {
      messenger.showSnackBar(SnackBar(content: Text(e.message)));
      _dropLocalEcho();
    } catch (e) {
      messenger.showSnackBar(SnackBar(content: Text('发送失败：$e')));
      _dropLocalEcho();
    }
    if (!mounted) return;
    setState(() => _sending = false);
  }

  /// 发送失败时移除乐观插入的本地用户气泡，避免留下未落库的幽灵消息
  void _dropLocalEcho() {
    if (!mounted) return;
    setState(() =>
        _messages.removeWhere((m) => '${m['id']}'.startsWith('local-')));
  }

  /// 高危动作确认：POST /sessions/{id}/actions/{actionId}/confirm（无 body）
  /// 定稿响应 ActionConfirmView；失败仍 HTTP 200，按 status/result.ok 判定并内联展示
  Future<void> _confirm(String actionId) async {
    if (_sessionId == null || _sending) return;
    final messenger = ScaffoldMessenger.of(context);
    final api = context.read<AuthState>().api;
    final sessionId = _sessionId!;
    setState(() => _sending = true);
    try {
      final data = await api.post(
          '/api/v2/ai/assistant/sessions/$sessionId/actions/$actionId/confirm');
      if (data is Map) {
        final view = Map<String, dynamic>.from(data);
        if (!mounted) return;
        setState(() => _confirmResults[actionId] = view);
        final result = view['result'];
        final ok = view['status'] == 'EXECUTED' ||
            (result is Map && result['ok'] == true);
        if (ok) {
          var title = '';
          if (result is Map) {
            title = _textOf(result['title']);
            if (title.isEmpty) title = _textOf(result['interviewId']);
          }
          messenger.showSnackBar(SnackBar(
              content: Text(title.isEmpty ? '执行成功' : '已创建模拟面试：$title')));
        } else {
          final err = _resultError(view);
          messenger.showSnackBar(SnackBar(
              content: Text('执行失败：${err.isEmpty ? '未知错误' : err}')));
        }
      }
    } on ApiException catch (e) {
      messenger.showSnackBar(SnackBar(content: Text(e.message)));
      // 404/409 等业务错误：动作不存在或已处理，卡片内联失败并收起按钮；网络错误允许重试
      if (e.status != 0 && mounted) {
        setState(() {
          _confirmResults[actionId] = {
            'status': 'FAILED',
            'error': {'code': 'HTTP_${e.status}', 'message': e.message},
            'result': {
              'ok': false,
              'error': {'code': 'HTTP_${e.status}', 'message': e.message},
            },
          };
        });
      }
    } catch (e) {
      messenger.showSnackBar(SnackBar(content: Text('确认失败：$e')));
    }
    if (!mounted) return;
    setState(() => _sending = false);
  }

  /// 消息宽容归一化：字段缺失/形状变化统一在此适配
  /// 定稿 MessageView = {id,role,content,toolCalls,createdAt}；toolCalls 仅 assistant 非空
  Map<String, dynamic> _normalizeMessage(Map<String, dynamic> m) {
    final toolCalls = m['toolCalls'];
    return {
      'id': '${m['id'] ?? ''}',
      'role': '${m['role'] ?? 'assistant'}',
      'content': '${m['content'] ?? ''}',
      'toolCalls':
          toolCalls is Map ? Map<String, dynamic>.from(toolCalls) : null,
      'createdAt': m['createdAt'],
    };
  }

  void _scrollToBottom() {
    if (!_scrollController.hasClients) return;
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (_scrollController.hasClients) {
        _scrollController.animateTo(
          _scrollController.position.maxScrollExtent,
          duration: const Duration(milliseconds: 200),
          curve: Curves.easeOut,
        );
      }
    });
  }

  void _openSessionsSheet() {
    showModalBottomSheet<void>(
      context: context,
      builder: (ctx) => SafeArea(
        child: Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            ListTile(
              leading: const Icon(Icons.add),
              title: const Text('新建会话'),
              onTap: () {
                Navigator.pop(ctx);
                _newSession();
              },
            ),
            const Divider(height: 1),
            Flexible(
              child: ListView(
                shrinkWrap: true,
                children: [
                  for (final s in _sessions)
                    ListTile(
                      leading:
                          const Icon(Icons.chat_bubble_outline, size: 20),
                      title: Text('${s['title'] ?? '新会话'}',
                          maxLines: 1,
                          overflow: TextOverflow.ellipsis,
                          style: const TextStyle(fontSize: 13.5)),
                      trailing: _sessionId == '${s['id']}'
                          ? const Icon(Icons.check,
                              size: 18, color: Colors.indigo)
                          : null,
                      onTap: () {
                        Navigator.pop(ctx);
                        _openSession('${s['id']}');
                      },
                    ),
                ],
              ),
            ),
          ],
        ),
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    final primary = Theme.of(context).primaryColor;
    return Scaffold(
      appBar: AppBar(
        title: const Text('问 AI', style: TextStyle(fontSize: 17)),
        backgroundColor: Colors.white,
        actions: [
          IconButton(
            tooltip: '会话列表',
            icon: const Icon(Icons.history),
            onPressed: _openSessionsSheet,
          ),
          const SizedBox(width: 4),
        ],
      ),
      body: _loadingSessions
          ? const Center(child: CircularProgressIndicator())
          : Column(
              children: [
                Expanded(
                  child: _error != null && _messages.isEmpty
                      ? Center(
                          child: Column(
                            mainAxisSize: MainAxisSize.min,
                            children: [
                              Text(_error!,
                                  textAlign: TextAlign.center,
                                  style: const TextStyle(color: Colors.red)),
                              const SizedBox(height: 12),
                              TextButton(
                                  onPressed: _newSession,
                                  child: const Text('新建会话')),
                            ],
                          ),
                        )
                      : _loadingMessages
                          ? const Center(
                              child: CircularProgressIndicator())
                          : _messages.isEmpty
                              ? Center(
                                  child: Column(
                                    mainAxisSize: MainAxisSize.min,
                                    children: [
                                      Icon(Icons.smart_toy_outlined,
                                          size: 56,
                                          color: primary.withOpacity(0.5)),
                                      const SizedBox(height: 12),
                                      const Text(
                                        '问求职全流程、系统使用问题\nAI 可直接帮你查进度、生成题组、创建模拟面试',
                                        textAlign: TextAlign.center,
                                        style: TextStyle(
                                            color: Colors.black45,
                                            height: 1.6),
                                      ),
                                    ],
                                  ),
                                )
                              : ListView.builder(
                                  controller: _scrollController,
                                  padding: const EdgeInsets.all(12),
                                  itemCount: _messages.length,
                                  itemBuilder: (context, i) => _MessageBubble(
                                    message: _messages[i],
                                    sending: _sending,
                                    confirmResults: _confirmResults,
                                    onConfirm: _confirm,
                                  ),
                                ),
                ),
                Container(
                  color: Colors.white,
                  padding: const EdgeInsets.fromLTRB(12, 8, 12, 8),
                  child: Row(
                    children: [
                      Expanded(
                        child: TextField(
                          controller: _inputController,
                          minLines: 1,
                          maxLines: 4,
                          textInputAction: TextInputAction.send,
                          onSubmitted: (_) => _send(),
                          decoration: InputDecoration(
                            hintText: _sessionId == null
                                ? '先在右上角新建会话'
                                : '输入问题…',
                            border: OutlineInputBorder(
                                borderRadius: BorderRadius.circular(24)),
                            isDense: true,
                            contentPadding:
                                const EdgeInsets.symmetric(
                                    horizontal: 16, vertical: 10),
                          ),
                        ),
                      ),
                      const SizedBox(width: 8),
                      _sending
                          ? const SizedBox(
                              width: 24,
                              height: 24,
                              child: CircularProgressIndicator(
                                  strokeWidth: 2))
                          : IconButton(
                              onPressed: _sessionId == null ? null : _send,
                              icon: Icon(Icons.send, color: primary),
                            ),
                    ],
                  ),
                ),
              ],
            ),
    );
  }
}

/// 单条消息气泡：user 右侧 / assistant 左侧；工具调用摘要可展开；待确认动作卡片
class _MessageBubble extends StatelessWidget {
  const _MessageBubble({
    required this.message,
    required this.sending,
    required this.confirmResults,
    required this.onConfirm,
  });

  final Map<String, dynamic> message;
  final bool sending;
  final Map<String, Map<String, dynamic>> confirmResults;
  final ValueChanged<String> onConfirm;

  @override
  Widget build(BuildContext context) {
    final isUser = '${message['role']}' == 'user';
    final content = '${message['content'] ?? ''}';
    final calls = _callsOf(message);
    final pendingCalls =
        calls.where((c) => _textOf(c['pendingActionId']).isNotEmpty).toList();
    return Align(
      alignment: isUser ? Alignment.centerRight : Alignment.centerLeft,
      child: Container(
        margin: const EdgeInsets.symmetric(vertical: 4),
        padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 10),
        constraints:
            BoxConstraints(maxWidth: MediaQuery.of(context).size.width * 0.82),
        decoration: BoxDecoration(
          color: isUser
              ? Theme.of(context).primaryColor.withOpacity(0.12)
              : Colors.white,
          borderRadius: BorderRadius.circular(12),
          border: Border.all(color: Colors.grey.shade200),
        ),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            if (content.isNotEmpty)
              Text(content,
                  style: const TextStyle(fontSize: 13.5, height: 1.5)),
            if (calls.isNotEmpty)
              Padding(
                padding: const EdgeInsets.only(top: 6),
                child: Theme(
                  data: Theme.of(context)
                      .copyWith(dividerColor: Colors.transparent),
                  child: ExpansionTile(
                    tilePadding: EdgeInsets.zero,
                    childrenPadding: const EdgeInsets.only(bottom: 4),
                    iconColor: Colors.black38,
                    title: Text('AI 做了什么（${calls.length} 次工具调用）',
                        style: const TextStyle(
                            fontSize: 12, color: Colors.black45)),
                    children: [
                      for (final call in calls) _toolCallBlock(call),
                    ],
                  ),
                ),
              ),
            for (final call in pendingCalls) _pendingCard(context, call),
          ],
        ),
      ),
    );
  }

  /// 单次工具调用：ok/工具名/耗时 头部 + JsonBlock 展示参数与摘要
  Widget _toolCallBlock(Map<String, dynamic> call) {
    final ok = call['ok'] == true;
    final name = _textOf(call['name']);
    final duration = call['durationMs'];
    return Padding(
      padding: const EdgeInsets.only(bottom: 8),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              Icon(
                ok ? Icons.check_circle_outline : Icons.error_outline,
                size: 14,
                color: ok ? Colors.green : Colors.red,
              ),
              const SizedBox(width: 4),
              Expanded(
                child: Text(name.isEmpty ? '工具调用' : name,
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: const TextStyle(
                        fontSize: 12.5, fontWeight: FontWeight.w600)),
              ),
              if (duration is num)
                Text('${duration.toInt()}ms',
                    style: const TextStyle(fontSize: 11, color: Colors.black45)),
            ],
          ),
          const SizedBox(height: 2),
          JsonBlock(data: call),
        ],
      ),
    );
  }

  /// 待确认动作卡片：preview 预览 + 确认按钮；确认后内联展示执行结果
  Widget _pendingCard(BuildContext context, Map<String, dynamic> call) {
    final actionId = _textOf(call['pendingActionId']);
    final preview = call['preview'];
    final result = confirmResults[actionId];
    return Container(
      margin: const EdgeInsets.only(top: 8),
      padding: const EdgeInsets.all(10),
      decoration: BoxDecoration(
        color: Colors.orange.withOpacity(0.08),
        borderRadius: BorderRadius.circular(8),
        border: Border.all(color: Colors.orange.withOpacity(0.4)),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: const [
              Icon(Icons.warning_amber_rounded, size: 16, color: Colors.orange),
              SizedBox(width: 4),
              Expanded(
                child: Text('待确认动作（涉及额度扣减）',
                    style: TextStyle(
                        fontSize: 12.5,
                        fontWeight: FontWeight.w600,
                        color: Colors.orange)),
              ),
            ],
          ),
          const SizedBox(height: 6),
          if (preview is Map)
            _PreviewBlock(preview: Map<String, dynamic>.from(preview))
          else
            JsonBlock(data: preview),
          const SizedBox(height: 8),
          if (result == null)
            SizedBox(
              width: double.infinity,
              child: FilledButton(
                onPressed: sending ? null : () => onConfirm(actionId),
                style: FilledButton.styleFrom(backgroundColor: Colors.orange),
                child: const Text('确认执行', style: TextStyle(fontSize: 13)),
              ),
            )
          else
            _ConfirmResultBlock(view: result),
        ],
      ),
    );
  }
}

/// 确认卡片预览（create_mock_interview 非空时才渲染）：
/// {type,interviewTitle,scenarioId,application?,round?,quotaNote}
class _PreviewBlock extends StatelessWidget {
  const _PreviewBlock({required this.preview});

  final Map<String, dynamic> preview;

  @override
  Widget build(BuildContext context) {
    final lines = <String>[];
    final title = _textOf(preview['interviewTitle']);
    lines.add('面试标题：${title.isEmpty ? '-' : title}');
    final scenarioId = _textOf(preview['scenarioId']);
    if (scenarioId.isNotEmpty) lines.add('面试场景：$scenarioId');
    final app = preview['application'];
    if (app is Map) {
      final company = _textOf(app['companyName']);
      final position = _textOf(app['positionTitle']);
      final status = _textOf(app['status']);
      final parts = <String>[
        if (company.isNotEmpty) company,
        if (position.isNotEmpty) position,
      ];
      lines.add('关联申请：${parts.isEmpty ? '-' : parts.join(' · ')}'
          '${status.isEmpty ? '' : '（${kApplicationStatusLabels[status] ?? status}）'}');
    }
    final round = preview['round'];
    if (round is Map) {
      final roundType = _textOf(round['roundType']);
      final status = _textOf(round['status']);
      final scheduled =
          round['scheduledAt'] == null ? '' : instantText(round['scheduledAt']);
      final roundText = <String>[
        if (roundType.isNotEmpty) roundType,
        if (status.isNotEmpty) kRoundStatusLabels[status] ?? status,
        if (scheduled.isNotEmpty) scheduled,
      ].join(' · ');
      lines.add('关联轮次：${roundText.isEmpty ? '-' : roundText}');
    }
    final quotaNote = _textOf(preview['quotaNote']);
    if (quotaNote.isNotEmpty) lines.add(quotaNote);
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        for (final line in lines)
          Padding(
            padding: const EdgeInsets.only(bottom: 3),
            child: Text(line, style: const TextStyle(fontSize: 12, height: 1.4)),
          ),
      ],
    );
  }
}

/// 确认结果内联展示：HTTP 200 的 EXECUTED/FAILED 均按 status + result.ok 判定
class _ConfirmResultBlock extends StatelessWidget {
  const _ConfirmResultBlock({required this.view});

  final Map<String, dynamic> view;

  @override
  Widget build(BuildContext context) {
    final result = view['result'];
    final ok =
        view['status'] == 'EXECUTED' || (result is Map && result['ok'] == true);
    final toolName = _textOf(view['toolName']);
    final lines = <String>[];
    if (ok) {
      if (result is Map) {
        final title = _textOf(result['title']);
        final interviewId = _textOf(result['interviewId']);
        final status = _textOf(result['status']);
        if (title.isNotEmpty || interviewId.isNotEmpty) {
          lines.add('面试：${title.isEmpty ? '模拟面试' : title}'
              '${interviewId.isEmpty ? '' : '（ID：$interviewId）'}');
        }
        if (status.isNotEmpty) lines.add('状态：$status');
        final nextStep = _textOf(result['nextStep']);
        if (nextStep.isNotEmpty) lines.add(nextStep);
      }
      if (lines.isEmpty) lines.add('执行成功');
    } else {
      final error = _resultError(view);
      lines.add(error.isEmpty ? '执行失败' : error);
    }
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Row(
          children: [
            Icon(ok ? Icons.check_circle : Icons.error,
                size: 15, color: ok ? Colors.green : Colors.red),
            const SizedBox(width: 4),
            Expanded(
              child: Text(
                '${ok ? '已执行' : '执行失败'}'
                '${toolName.isEmpty ? '' : '（$toolName）'}',
                style: TextStyle(
                    fontSize: 12.5,
                    fontWeight: FontWeight.w600,
                    color: ok ? Colors.green : Colors.red),
              ),
            ),
          ],
        ),
        const SizedBox(height: 4),
        for (final line in lines)
          Padding(
            padding: const EdgeInsets.only(bottom: 3),
            child: Text(line, style: const TextStyle(fontSize: 12, height: 1.45)),
          ),
      ],
    );
  }
}

/// null / "null" 统一视作空串，避免模板字符串出现字面 null
String _textOf(dynamic v) {
  if (v == null) return '';
  final s = '$v';
  return s == 'null' ? '' : s;
}

/// 从 ActionConfirmView 提取失败原因（error 与 result.error 双通道，后端两者同步携带）
String _resultError(Map<String, dynamic> view) {
  final direct = view['error'];
  if (direct is Map) {
    final msg = _textOf(direct['message']);
    if (msg.isNotEmpty) return msg;
  }
  final result = view['result'];
  if (result is Map) {
    final nested = result['error'];
    if (nested is Map) {
      final msg = _textOf(nested['message']);
      if (msg.isNotEmpty) return msg;
    }
    return _textOf(result['message']);
  }
  return '';
}

/// 提取 assistant 消息的 toolCalls.calls（定稿：{rounds, calls:[...]}，键恒存在）
List<Map<String, dynamic>> _callsOf(Map<String, dynamic> message) {
  final toolCalls = message['toolCalls'];
  if (toolCalls is! Map) return const [];
  final calls = toolCalls['calls'];
  if (calls is! List) return const [];
  return calls
      .whereType<Map>()
      .map((e) => Map<String, dynamic>.from(e))
      .toList();
}
