package com.aiinterview.v2.ai.assistant.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.Map;

/** 后台自定义的 HTTP/Webhook 智能体工具定义；headers 以 AES-GCM 加密落库。 */
@Entity
@Table(name = "custom_agent_tool")
public class CustomAgentTool {

    /** 适用范围：全局助手 / 面试准备助手 / 两者。 */
    public enum Scope {
        ASSISTANT, PREPARATION, BOTH
    }

    @Id
    @Column(length = 36)
    private String id;

    @Column(nullable = false, unique = true, length = 64)
    private String name;

    @Column(nullable = false, length = 16)
    private String scope = Scope.ASSISTANT.name();

    @Column(nullable = false, columnDefinition = "text")
    private String description = "";

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private Map<String, Object> parametersSchema = Map.of();

    @Column(name = "http_method", nullable = false, length = 8)
    private String httpMethod = "POST";

    @Column(nullable = false, length = 512)
    private String url = "";

    @Column(name = "headers_enc", nullable = false, columnDefinition = "text")
    private String headersEnc = "";

    @Column(name = "body_template", columnDefinition = "text")
    private String bodyTemplate;

    @Column(name = "timeout_ms", nullable = false)
    private int timeoutMs = 5000;

    @Column(nullable = false)
    private boolean enabled = true;

    @Column(name = "high_risk", nullable = false)
    private boolean highRisk = false;

    @Column(nullable = false, length = 255)
    private String remark = "";

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public CustomAgentTool() {
    }

    public void touch() {
        this.updatedAt = Instant.now();
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getScope() {
        return scope;
    }

    public void setScope(String scope) {
        this.scope = scope;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public Map<String, Object> getParametersSchema() {
        return parametersSchema;
    }

    public void setParametersSchema(Map<String, Object> parametersSchema) {
        this.parametersSchema = parametersSchema;
    }

    public String getHttpMethod() {
        return httpMethod;
    }

    public void setHttpMethod(String httpMethod) {
        this.httpMethod = httpMethod;
    }

    public String getUrl() {
        return url;
    }

    public void setUrl(String url) {
        this.url = url;
    }

    public String getHeadersEnc() {
        return headersEnc;
    }

    public void setHeadersEnc(String headersEnc) {
        this.headersEnc = headersEnc;
    }

    public String getBodyTemplate() {
        return bodyTemplate;
    }

    public void setBodyTemplate(String bodyTemplate) {
        this.bodyTemplate = bodyTemplate;
    }

    public int getTimeoutMs() {
        return timeoutMs;
    }

    public void setTimeoutMs(int timeoutMs) {
        this.timeoutMs = timeoutMs;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public boolean isHighRisk() {
        return highRisk;
    }

    public void setHighRisk(boolean highRisk) {
        this.highRisk = highRisk;
    }

    public String getRemark() {
        return remark;
    }

    public void setRemark(String remark) {
        this.remark = remark;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}
