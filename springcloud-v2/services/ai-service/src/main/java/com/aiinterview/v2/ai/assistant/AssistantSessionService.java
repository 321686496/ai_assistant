package com.aiinterview.v2.ai.assistant;

import com.aiinterview.v2.ai.assistant.entity.AssistantMessage;
import com.aiinterview.v2.ai.assistant.entity.AssistantSession;
import com.aiinterview.v2.ai.assistant.repository.AssistantMessageRepository;
import com.aiinterview.v2.ai.assistant.repository.AssistantSessionRepository;
import com.aiinterview.v2.ai.service.AiGateway;
import com.aiinterview.v2.common.error.BusinessException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.UserMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 智能体会话编排：创建/列表/历史/发消息（requestId 幂等 + 行锁串行化 + 历史预算）。
 * 区别于 prepare 包的内存态 + JdbcTemplate 模式，本服务用 JPA 将会话与消息全量持久化到
 * ai.assistant_sessions / ai.assistant_messages。
 * 流式发送把「用户消息 + 占位回复 + 会话标题」独立成短事务先行提交，再分段增量落库，
 * 因此刷新页面时不会丢失进行中的对话。
 */
@Service
public class AssistantSessionService {

    private static final Logger log = LoggerFactory.getLogger(AssistantSessionService.class);
    /** 历史字符预算：工具清单 + 系统提示词占位，较 prepare 的 48k 收紧一半。 */
    static final int HISTORY_CHARACTER_BUDGET = 24_000;
    static final String AI_DOWN_REPLY = AssistantAgent.AI_DOWN_REPLY;
    /** 流式增量落库节流间隔（毫秒）与最小字符增量。 */
    static final long FLUSH_INTERVAL_MS = 1_200L;
    static final int FLUSH_MIN_CHARS = 600;

    private final AssistantSessionRepository sessionRepository;
    private final AssistantMessageRepository messageRepository;
    private final AssistantAgent agent;
    private final ObjectMapper mapper;
    private final TransactionTemplate tx;

    public AssistantSessionService(AssistantSessionRepository sessionRepository,
                                   AssistantMessageRepository messageRepository,
                                   AssistantAgent agent, ObjectMapper mapper, TransactionTemplate tx) {
        this.sessionRepository = sessionRepository;
        this.messageRepository = messageRepository;
        this.agent = agent;
        this.mapper = mapper;
        this.tx = tx;
    }

    public record SessionView(String id, String title, Instant createdAt, Instant updatedAt) {

        static SessionView of(AssistantSession session) {
            return new SessionView(session.getId(), session.getTitle(),
                    session.getCreatedAt(), session.getUpdatedAt());
        }
    }

    public record MessageView(String id, String role, String content, JsonNode toolCalls,
                              Instant createdAt, String status) {

        public MessageView(String id, String role, String content, JsonNode toolCalls, Instant createdAt) {
            this(id, role, content, toolCalls, createdAt, AssistantMessage.STATUS_COMPLETE);
        }
    }

    public record SendMessageView(SessionView session, MessageView userMessage, MessageView assistantMessage) {
    }

    /** 流式发送首阶段提交结果（用户消息与占位回复已落库，可安全刷新）。 */
    private record TurnStart(SessionView session, MessageView userMessage, MessageView assistantMessage,
                             boolean replay, String assistantMessageId,
                             List<ChatMessage> history, String toolProtocol) {
    }

    @Transactional
    public SessionView create(String userId, String title) {
        AssistantSession session = AssistantSession.create(UUID.randomUUID().toString(), userId);
        if (title != null && !title.isBlank()) {
            // autoTitle 自带 160 字截断，且新建会话标题恒为默认值，此处直接采用用户命名
            session.autoTitle(title);
        }
        return SessionView.of(sessionRepository.save(session));
    }

    @Transactional(readOnly = true)
    public List<SessionView> list(String userId) {
        return sessionRepository.findByUserIdOrderByUpdatedAtDesc(userId).stream()
                .map(SessionView::of)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<MessageView> messages(String userId, String sessionId) {
        requireSession(userId, sessionId);
        return messageRepository.findBySessionIdOrderByCreatedAtAscIdAsc(sessionId).stream()
                .map(this::toView)
                .toList();
    }

    @Transactional
    public SendMessageView send(String userId, String sessionId, String requestId, String content) {
        return sendInternal(userId, sessionId, requestId, content, null);
    }

    /**
     * 流式发送（SSE）：不再把长耗时模型调用包在单个事务里。
     * 1) 短事务先落库用户消息、会话标题与 STREAMING 占位回复；
     * 2) 模型生成期间由监听器节流增量更新占位回复；
     * 3) 结束后短事务写入最终正文与工具轨迹，并解除 STREAMING 状态。
     * requestId 幂等重放不触发任何回调，仅返回既有消息由调用方下发 done。
     */
    public SendMessageView sendStream(String userId, String sessionId, String requestId, String content,
                                      AssistantAgent.StreamListener listener) {
        TurnStart start = tx.execute(status -> startStreamInternal(userId, sessionId, requestId, content));
        if (start.replay) {
            return new SendMessageView(start.session(), start.userMessage(), start.assistantMessage());
        }

        PersistingStreamListener sink = new PersistingStreamListener(
                listener == null ? AssistantAgent.StreamListener.NOOP : listener,
                userId, sessionId, start.assistantMessageId());
        AssistantAgent.Reply reply;
        try {
            reply = agent.replyStream(userId, sessionId, start.history(), start.toolProtocol(), sink);
        } catch (AiGateway.AiUnavailableException e) {
            log.warn("智能体模型调用失败，兜底降级 sessionId={}: {}", sessionId, e.getMessage());
            reply = downReply(start.toolProtocol());
        } catch (RuntimeException e) {
            // 异常收尾：把已生成片段封口，避免刷新后一直停在「生成中」
            String partialContent = sink.contentSnapshot();
            String partialTrace = sink.traceSnapshot();
            tx.executeWithoutResult(status ->
                    abortStreamInternal(userId, sessionId, start.assistantMessageId(), partialContent, partialTrace));
            throw e;
        }
        AssistantAgent.Reply finalReply = reply;
        return tx.execute(status -> finishStreamInternal(
                userId, sessionId, start.assistantMessageId(), finalReply, start.userMessage()));
    }

    /** 同步校验会话归属（供 SSE 端点在建立流之前返回 404，而不是以 error 事件收场）。 */
    @Transactional(readOnly = true)
    public void assertOwned(String userId, String sessionId) {
        requireSession(userId, sessionId);
    }

    private TurnStart startStreamInternal(String userId, String sessionId, String requestId, String content) {
        AssistantSession session = sessionRepository.findByIdForUpdate(sessionId)
                .filter(candidate -> candidate.getUserId().equals(userId))
                .orElseThrow(() -> BusinessException.notFound("SESSION_NOT_FOUND", "会话不存在"));
        Optional<AssistantMessage> existingUser = messageRepository.findBySessionIdAndRequestId(sessionId, requestId);
        if (existingUser.isPresent()) {
            MessageView userView = toView(existingUser.get());
            MessageView assistantView = messageRepository.findByReplyToId(existingUser.get().getId())
                    .map(this::toView)
                    .orElse(null);
            return new TurnStart(SessionView.of(session), userView, assistantView, true,
                    assistantView == null ? "" : assistantView.id(), List.of(), session.getToolProtocol());
        }

        List<ChatMessage> history = buildHistory(
                messageRepository.findBySessionIdOrderByCreatedAtAscIdAsc(sessionId), content);
        AssistantMessage userMessage = AssistantMessage.user(UUID.randomUUID().toString(),
                sessionId, requestId, content);
        AssistantMessage assistantMessage = AssistantMessage.assistantStreaming(
                UUID.randomUUID().toString(), sessionId, userMessage.getId());
        messageRepository.save(userMessage);
        messageRepository.save(assistantMessage);
        session.autoTitle(content);
        session.touch();
        sessionRepository.save(session);
        return new TurnStart(SessionView.of(session), toView(userMessage), toView(assistantMessage),
                false, assistantMessage.getId(), history, session.getToolProtocol());
    }

    private SendMessageView finishStreamInternal(String userId, String sessionId, String assistantMessageId,
                                                 AssistantAgent.Reply reply, MessageView userMessage) {
        AssistantSession session = requireSession(userId, sessionId);
        AssistantMessage assistant = streamingMessageOf(userId, sessionId, assistantMessageId);
        assistant.complete(reply.content(), reply.toolCalls().toString());
        messageRepository.save(assistant);
        // 回填协议降级结果（applyToolProtocol 幂等，NATIVE 时为 no-op）
        session.applyToolProtocol(reply.toolProtocol());
        session.touch();
        sessionRepository.save(session);
        return new SendMessageView(SessionView.of(session), userMessage, toView(assistant));
    }

    private void appendStreamInternal(String userId, String sessionId, String assistantMessageId,
                                      String content, String toolCallsJson) {
        AssistantMessage assistant = streamingMessageOf(userId, sessionId, assistantMessageId);
        if (!assistant.isStreaming()) {
            return;
        }
        assistant.updateStreaming(content, toolCallsJson);
        messageRepository.save(assistant);
    }

    private void abortStreamInternal(String userId, String sessionId, String assistantMessageId,
                                     String content, String toolCallsJson) {
        AssistantMessage assistant = streamingMessageOf(userId, sessionId, assistantMessageId);
        if (!assistant.isStreaming()) {
            return;
        }
        assistant.complete(content, toolCallsJson);
        messageRepository.save(assistant);
    }

    private AssistantMessage streamingMessageOf(String userId, String sessionId, String assistantMessageId) {
        requireSession(userId, sessionId);
        return messageRepository.findById(assistantMessageId)
                .filter(msg -> msg.isAssistant() && sessionId.equals(msg.getSessionId()))
                .orElseThrow(() -> BusinessException.notFound("MESSAGE_NOT_FOUND", "回复消息不存在"));
    }

    /** 流式监听器代理：实时下发 SSE 事件，同时按时间/字符阈值节流落库增量内容。 */
    private final class PersistingStreamListener implements AssistantAgent.StreamListener {

        private final AssistantAgent.StreamListener delegate;
        private final String userId;
        private final String sessionId;
        private final String assistantMessageId;
        private final StringBuilder content = new StringBuilder();
        private final StringBuilder thinking = new StringBuilder();
        private final ArrayNode calls;
        private long lastFlush = System.currentTimeMillis();

        private PersistingStreamListener(AssistantAgent.StreamListener delegate, String userId,
                                         String sessionId, String assistantMessageId) {
            this.delegate = delegate;
            this.userId = userId;
            this.sessionId = sessionId;
            this.assistantMessageId = assistantMessageId;
            this.calls = mapper.createArrayNode();
        }

        @Override
        public void onThinkingDelta(String delta) {
            if (delta == null || delta.isEmpty()) return;
            if (thinking.length() < AssistantAgent.MAX_THINKING_CHARS) {
                int room = AssistantAgent.MAX_THINKING_CHARS - thinking.length();
                thinking.append(delta.length() > room ? delta.substring(0, room) : delta);
            }
            delegate.onThinkingDelta(delta);
            flushIfNeeded();
        }

        @Override
        public void onContentDelta(String delta) {
            if (delta == null || delta.isEmpty()) return;
            content.append(delta);
            delegate.onContentDelta(delta);
            flushIfNeeded();
        }

        @Override
        public void onToolStart(int seq, String name, JsonNode arguments) {
            delegate.onToolStart(seq, name, arguments);
        }

        @Override
        public void onToolEnd(JsonNode call) {
            if (call != null) calls.add(call);
            delegate.onToolEnd(call);
            flushIfNeeded();
        }

        private String contentSnapshot() {
            return content.toString();
        }

        private String traceSnapshot() {
            ObjectNode trace = mapper.createObjectNode();
            trace.put("rounds", calls.size());
            trace.put("thinking", thinking.toString());
            trace.set("calls", calls.deepCopy());
            return trace.toString();
        }

        private void flushIfNeeded() {
            long now = System.currentTimeMillis();
            if (now - lastFlush < FLUSH_INTERVAL_MS && content.length() < FLUSH_MIN_CHARS) {
                return;
            }
            String text = contentSnapshot();
            String trace = traceSnapshot();
            lastFlush = now;
            try {
                tx.executeWithoutResult(status ->
                        appendStreamInternal(userId, sessionId, assistantMessageId, text, trace));
            } catch (Exception e) {
                // 增量落库失败不应中断当前生成，最终 finishStreamInternal 会完整覆盖
                log.warn("智能体流式增量落库失败 sessionId={} messageId={}: {}",
                        sessionId, assistantMessageId, e.getMessage());
            }
        }
    }

    private SendMessageView sendInternal(String userId, String sessionId, String requestId, String content,
                                         AssistantAgent.StreamListener listener) {
        AssistantSession session = sessionRepository.findByIdForUpdate(sessionId)
                .filter(candidate -> candidate.getUserId().equals(userId))
                .orElseThrow(() -> BusinessException.notFound("SESSION_NOT_FOUND", "会话不存在"));
        Optional<AssistantMessage> existingUser = messageRepository.findBySessionIdAndRequestId(sessionId, requestId);
        if (existingUser.isPresent()) {
            MessageView userView = toView(existingUser.get());
            MessageView assistantView = messageRepository.findByReplyToId(existingUser.get().getId())
                    .map(this::toView)
                    .orElse(null);
            return new SendMessageView(SessionView.of(session), userView, assistantView);
        }

        List<ChatMessage> history = buildHistory(
                messageRepository.findBySessionIdOrderByCreatedAtAscIdAsc(sessionId), content);
        AssistantAgent.Reply reply;
        try {
            reply = listener == null
                    ? agent.reply(userId, sessionId, history, session.getToolProtocol())
                    : agent.replyStream(userId, sessionId, history, session.getToolProtocol(), listener);
        } catch (AiGateway.AiUnavailableException e) {
            log.warn("智能体模型调用失败，兜底降级 sessionId={}: {}", sessionId, e.getMessage());
            reply = downReply(session.getToolProtocol());
        }

        AssistantMessage userMessage = AssistantMessage.user(UUID.randomUUID().toString(),
                sessionId, requestId, content);
        AssistantMessage assistantMessage = AssistantMessage.assistant(UUID.randomUUID().toString(),
                sessionId, userMessage.getId(), reply.content(), reply.toolCalls().toString());
        messageRepository.save(userMessage);
        messageRepository.save(assistantMessage);
        // 回填协议降级结果（applyToolProtocol 幂等，NATIVE 时为 no-op）
        session.applyToolProtocol(reply.toolProtocol());
        session.autoTitle(content);
        session.touch();
        sessionRepository.save(session);
        return new SendMessageView(SessionView.of(session), toView(userMessage), toView(assistantMessage));
    }

    private AssistantAgent.Reply downReply(String toolProtocol) {
        try {
            return new AssistantAgent.Reply(AI_DOWN_REPLY,
                    mapper.readTree("{\"rounds\":0,\"thinking\":\"\",\"calls\":[]}"), toolProtocol);
        } catch (Exception parseError) {
            return new AssistantAgent.Reply(AI_DOWN_REPLY, emptyTrace(), toolProtocol);
        }
    }

    // ---------- 内部工具 ----------

    private AssistantSession requireSession(String userId, String sessionId) {
        AssistantSession session = sessionRepository.findById(sessionId).orElse(null);
        if (session == null || !session.getUserId().equals(userId)) {
            throw BusinessException.notFound("SESSION_NOT_FOUND", "会话不存在");
        }
        return session;
    }

    /**
     * 对齐 prepare 包 buildHistory：成对回填历史并遵守字符预算（仅文本，不含 toolCalls），
     * 最终列表按时间正序、本轮用户消息在末位——AssistantAgent 的模型上下文拼装、提示词平铺
     * 与 lastUserText 取本轮输入均依赖该顺序。
     */
    private List<ChatMessage> buildHistory(List<AssistantMessage> prior, String current) {
        List<ChatMessage> history = new ArrayList<>();
        int characters = current.length();
        for (int i = prior.size() - 1; i >= 0; ) {
            AssistantMessage assistant = prior.get(i--);
            AssistantMessage user = i >= 0 ? prior.get(i--) : null;
            if (!assistant.isAssistant() || user == null || user.isAssistant()) {
                continue;
            }
            int size = user.getContent().length() + assistant.getContent().length();
            if (characters + size > HISTORY_CHARACTER_BUDGET) {
                break;
            }
            history.add(0, AiMessage.from(assistant.getContent()));
            history.add(0, UserMessage.from(user.getContent()));
            characters += size;
        }
        history.add(UserMessage.from(current));
        return history;
    }

    private MessageView toView(AssistantMessage message) {
        JsonNode toolCalls = null;
        if (message.isAssistant()) {
            try {
                toolCalls = mapper.readTree(message.getToolCallsJson());
            } catch (Exception e) {
                toolCalls = emptyTrace();
            }
        }
        return new MessageView(message.getId(), message.getRole(), message.getContent(),
                toolCalls, message.getCreatedAt(), message.getStatus());
    }

    private JsonNode emptyTrace() {
        try {
            return mapper.readTree("{\"rounds\":0,\"thinking\":\"\",\"calls\":[]}");
        } catch (Exception e) {
            return mapper.createObjectNode();
        }
    }
}
