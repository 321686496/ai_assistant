package com.aiinterview.v2.ai.assistant.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * 智能体会话（持久化，区别于 prepare 包内存态会话）。
 * tool_protocol 记录工具调用协议：NATIVE（LangChain4j 工具规范）/ PROMPT（提示词 JSON 指令降级），
 * 网关不支持原生工具调用时按会话永久降级，避免每轮重复付出失败调用成本。
 */
@Entity
@Table(name = "assistant_sessions")
public class AssistantSession {

    public static final String DEFAULT_TITLE = "新的对话";

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "user_id", nullable = false, length = 36)
    private String userId;

    @Column(nullable = false, length = 160)
    private String title = DEFAULT_TITLE;

    @Column(name = "tool_protocol", nullable = false, length = 16)
    private String toolProtocol = "NATIVE";

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected AssistantSession() {
    }

    public static AssistantSession create(String id, String userId) {
        AssistantSession session = new AssistantSession();
        Instant now = Instant.now();
        session.id = id;
        session.userId = userId;
        session.createdAt = now;
        session.updatedAt = now;
        return session;
    }

    /** 首条用户消息自动命名（对齐 prepare 会话模式），后续消息不覆盖。 */
    public void autoTitle(String content) {
        if (DEFAULT_TITLE.equals(this.title) && content != null && !content.isBlank()) {
            String trimmed = content.trim();
            this.title = trimmed.length() <= 160 ? trimmed : trimmed.substring(0, 160);
        }
    }

    /** 仅接受 NATIVE/PROMPT，其他值归一化为 NATIVE。 */
    public void applyToolProtocol(String protocol) {
        this.toolProtocol = "PROMPT".equals(protocol) ? "PROMPT" : "NATIVE";
    }

    public void touch() {
        this.updatedAt = Instant.now();
    }

    public String getId() {
        return id;
    }

    public String getUserId() {
        return userId;
    }

    public String getTitle() {
        return title;
    }

    public String getToolProtocol() {
        return toolProtocol;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
