package com.aiinterview.v2.ai.assistant;

import com.aiinterview.v2.ai.assistant.entity.AssistantMessage;
import com.aiinterview.v2.ai.assistant.entity.AssistantSession;
import com.aiinterview.v2.ai.assistant.repository.AssistantMessageRepository;
import com.aiinterview.v2.ai.assistant.repository.AssistantSessionRepository;
import com.aiinterview.v2.ai.service.AiGateway;
import com.aiinterview.v2.common.error.BusinessException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.UserMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 智能体会话编排：创建/列表/历史/发消息（requestId 幂等 + 行锁串行化 + 历史预算）。
 * 区别于 prepare 包的内存态 + JdbcTemplate 模式，本服务用 JPA 将会话与消息全量持久化到
 * ai.assistant_sessions / ai.assistant_messages。
 */
@Service
public class AssistantSessionService {

    private static final Logger log = LoggerFactory.getLogger(AssistantSessionService.class);
    /** 历史字符预算：工具清单 + 系统提示词占位，较 prepare 的 48k 收紧一半。 */
    static final int HISTORY_CHARACTER_BUDGET = 24_000;
    static final String AI_DOWN_REPLY = AssistantAgent.AI_DOWN_REPLY;

    private final AssistantSessionRepository sessionRepository;
    private final AssistantMessageRepository messageRepository;
    private final AssistantAgent agent;
    private final ObjectMapper mapper;

    public AssistantSessionService(AssistantSessionRepository sessionRepository,
                                   AssistantMessageRepository messageRepository,
                                   AssistantAgent agent, ObjectMapper mapper) {
        this.sessionRepository = sessionRepository;
        this.messageRepository = messageRepository;
        this.agent = agent;
        this.mapper = mapper;
    }

    public record SessionView(String id, String title, Instant createdAt, Instant updatedAt) {

        static SessionView of(AssistantSession session) {
            return new SessionView(session.getId(), session.getTitle(),
                    session.getCreatedAt(), session.getUpdatedAt());
        }
    }

    public record MessageView(String id, String role, String content, JsonNode toolCalls, Instant createdAt) {
    }

    public record SendMessageView(SessionView session, MessageView userMessage, MessageView assistantMessage) {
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
     * 流式发送（SSE）：与 send 同一套幂等/行锁/落库逻辑，区别是模型调用走 agent.replyStream，
     * 思考、正文与工具事件经 listener 实时回调；幂等重放不触发任何回调，仅由调用方下发 done。
     */
    @Transactional
    public SendMessageView sendStream(String userId, String sessionId, String requestId, String content,
                                      AssistantAgent.StreamListener listener) {
        return sendInternal(userId, sessionId, requestId, content, listener);
    }

    /** 同步校验会话归属（供 SSE 端点在建立流之前返回 404，而不是以 error 事件收场）。 */
    @Transactional(readOnly = true)
    public void assertOwned(String userId, String sessionId) {
        requireSession(userId, sessionId);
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
                toolCalls, message.getCreatedAt());
    }

    private JsonNode emptyTrace() {
        try {
            return mapper.readTree("{\"rounds\":0,\"thinking\":\"\",\"calls\":[]}");
        } catch (Exception e) {
            return mapper.createObjectNode();
        }
    }
}
