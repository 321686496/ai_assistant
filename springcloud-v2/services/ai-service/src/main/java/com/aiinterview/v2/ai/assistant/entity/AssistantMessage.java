package com.aiinterview.v2.ai.assistant.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * 智能体消息。user 消息携带 requestId（幂等键）；assistant 消息通过 replyToId 关联其回答的
 * user 消息（幂等重放取回），toolCallsJson 落库每轮工具调用溯源。
 */
@Entity
@Table(name = "assistant_messages")
public class AssistantMessage {

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "session_id", nullable = false, length = 36)
    private String sessionId;

    @Column(name = "request_id", length = 36)
    private String requestId;

    @Column(name = "reply_to_id", length = 36)
    private String replyToId;

    @Column(nullable = false, length = 16)
    private String role;

    @Column(nullable = false, columnDefinition = "text")
    private String content;

    @Column(name = "tool_calls_json", nullable = false, columnDefinition = "text")
    private String toolCallsJson = "{}";

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected AssistantMessage() {
    }

    public static AssistantMessage user(String id, String sessionId, String requestId, String content) {
        AssistantMessage message = new AssistantMessage();
        message.id = id;
        message.sessionId = sessionId;
        message.requestId = requestId;
        message.role = "user";
        message.content = content;
        message.createdAt = Instant.now();
        return message;
    }

    public static AssistantMessage assistant(String id, String sessionId, String replyToId,
                                            String content, String toolCallsJson) {
        AssistantMessage message = new AssistantMessage();
        message.id = id;
        message.sessionId = sessionId;
        message.replyToId = replyToId;
        message.role = "assistant";
        message.content = content;
        message.toolCallsJson = toolCallsJson == null || toolCallsJson.isBlank() ? "{}" : toolCallsJson;
        message.createdAt = Instant.now();
        return message;
    }

    public boolean isAssistant() {
        return "assistant".equals(role);
    }

    public String getId() {
        return id;
    }

    public String getSessionId() {
        return sessionId;
    }

    public String getRequestId() {
        return requestId;
    }

    public String getReplyToId() {
        return replyToId;
    }

    public String getRole() {
        return role;
    }

    public String getContent() {
        return content;
    }

    public String getToolCallsJson() {
        return toolCallsJson;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
