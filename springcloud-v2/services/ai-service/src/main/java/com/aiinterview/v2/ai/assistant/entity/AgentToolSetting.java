package com.aiinterview.v2.ai.assistant.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/** 内置智能体工具的后台配置：启用开关与可选描述覆盖。 */
@Entity
@Table(name = "agent_tool_setting")
public class AgentToolSetting {

    @Id
    @Column(length = 64)
    private String name;

    @Column(nullable = false)
    private boolean enabled = true;

    @Column(name = "description_override", columnDefinition = "text")
    private String descriptionOverride;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public AgentToolSetting() {
    }

    public AgentToolSetting(String name, boolean enabled, String descriptionOverride) {
        this.name = name;
        this.enabled = enabled;
        this.descriptionOverride = descriptionOverride;
        this.updatedAt = Instant.now();
    }

    public void touch() {
        this.updatedAt = Instant.now();
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getDescriptionOverride() {
        return descriptionOverride;
    }

    public void setDescriptionOverride(String descriptionOverride) {
        this.descriptionOverride = descriptionOverride;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}
