package com.aiinterview.v2.ai.assistant.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * 高危动作确认记录：create_mock_interview 首轮工具调用只创建 PENDING 预览卡片，
 * 用户确认后执行并落终态（EXECUTED/FAILED）。状态机：PENDING → EXECUTED | FAILED，不可逆。
 */
@Entity
@Table(name = "assistant_pending_actions")
public class AssistantPendingAction {

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "session_id", nullable = false, length = 36)
    private String sessionId;

    @Column(name = "user_id", nullable = false, length = 36)
    private String userId;

    @Column(name = "tool_name", nullable = false, length = 64)
    private String toolName;

    /** 模型入参原样 JSON（确认执行以此为准，不使用模型转述）。 */
    @Column(name = "arguments_json", nullable = false, columnDefinition = "text")
    private String argumentsJson;

    /** 预览卡片 JSON。 */
    @Column(name = "preview_json", nullable = false, columnDefinition = "text")
    private String previewJson;

    @Column(nullable = false, length = 16)
    private String status = "PENDING";

    @Column(name = "result_json", columnDefinition = "text")
    private String resultJson;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "executed_at")
    private Instant executedAt;

    protected AssistantPendingAction() {
    }

    public static AssistantPendingAction create(String id, String sessionId, String userId,
                                               String toolName, String argumentsJson, String previewJson) {
        AssistantPendingAction action = new AssistantPendingAction();
        action.id = id;
        action.sessionId = sessionId;
        action.userId = userId;
        action.toolName = toolName;
        action.argumentsJson = argumentsJson;
        action.previewJson = previewJson;
        action.createdAt = Instant.now();
        return action;
    }

    public boolean isPending() {
        return "PENDING".equals(status);
    }

    public void markExecuted(String resultJson) {
        this.status = "EXECUTED";
        this.resultJson = resultJson;
        this.executedAt = Instant.now();
    }

    public void markFailed(String resultJson) {
        this.status = "FAILED";
        this.resultJson = resultJson;
        this.executedAt = Instant.now();
    }

    public String getId() {
        return id;
    }

    public String getSessionId() {
        return sessionId;
    }

    public String getUserId() {
        return userId;
    }

    public String getToolName() {
        return toolName;
    }

    public String getArgumentsJson() {
        return argumentsJson;
    }

    public String getPreviewJson() {
        return previewJson;
    }

    public String getStatus() {
        return status;
    }

    public String getResultJson() {
        return resultJson;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getExecutedAt() {
        return executedAt;
    }
}
