package com.aiinterview.v2.ai.assistant.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * 智能体消息。user 消息携带 requestId（幂等键）；assistant 消息通过 replyToId 关联其回答的
 * user 消息（幂等重放取回），toolCallsJson 落库每轮工具调用溯源。
 * status=STREAMING 表示流式生成中的占位消息，刷新页面时仍可见并持续跟随最新落库内容。
 */
@Entity
@Table(name = "assistant_messages")
public class AssistantMessage {

    public static final String STATUS_STREAMING = "STREAMING";
    public static final String STATUS_COMPLETE = "COMPLETE";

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

    @Column(nullable = false, length = 16)
    private String status = STATUS_COMPLETE;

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
        message.status = STATUS_COMPLETE;
        message.createdAt = Instant.now();
        return message;
    }

    /** 流式生成开始时创建的占位回复，刷新页面后可立即看到当前进度 */
    public static AssistantMessage assistantStreaming(String id, String sessionId, String replyToId) {
        AssistantMessage message = assistant(id, sessionId, replyToId, "", "{}");
        message.status = STATUS_STREAMING;
        return message;
    }

    /** 流式增量落库：只更新内容与已收集的推理/工具轨迹 */
    public void updateStreaming(String content, String toolCallsJson) {
        this.content = content == null ? "" : content;
        this.toolCallsJson = toolCallsJson == null || toolCallsJson.isBlank() ? "{}" : toolCallsJson;
    }

    /** 流式结束：写入最终内容与完整工具轨迹并解除生成中状态 */
    public void complete(String content, String toolCallsJson) {
        updateStreaming(content, toolCallsJson);
        this.status = STATUS_COMPLETE;
    }

    public boolean isAssistant() {
        return "assistant".equals(role);
    }

    public boolean isStreaming() {
        return STATUS_STREAMING.equals(status);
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

    public String getStatus() {
        return status;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
