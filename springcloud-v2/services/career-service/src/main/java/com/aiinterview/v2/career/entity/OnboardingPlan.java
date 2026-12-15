package com.aiinterview.v2.career.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/** 入职计划：与申请一对一；checklistJson/goalsJson(30/60/90 天) 为 AI 产出，用户可编辑覆盖。 */
@Entity
@Table(name = "onboarding_plans")
public class OnboardingPlan {

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "application_id", nullable = false, unique = true, length = 36)
    private String applicationId;

    @Column(name = "checklist_json", nullable = false, columnDefinition = "text")
    private String checklistJson = "[]";

    @Column(name = "goals_json", nullable = false, columnDefinition = "text")
    private String goalsJson = "{}";

    @Column(name = "generated_at")
    private Instant generatedAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected OnboardingPlan() {
    }

    public static OnboardingPlan create(String id, String applicationId, String checklistJson, String goalsJson) {
        OnboardingPlan plan = new OnboardingPlan();
        Instant now = Instant.now();
        plan.id = id;
        plan.applicationId = applicationId;
        plan.checklistJson = checklistJson == null ? "[]" : checklistJson;
        plan.goalsJson = goalsJson == null ? "{}" : goalsJson;
        plan.generatedAt = now;
        plan.createdAt = now;
        plan.updatedAt = now;
        return plan;
    }

    public void regenerate(String checklistJson, String goalsJson) {
        if (checklistJson != null) {
            this.checklistJson = checklistJson;
        }
        if (goalsJson != null) {
            this.goalsJson = goalsJson;
        }
        this.generatedAt = Instant.now();
        this.updatedAt = Instant.now();
    }

    /** 用户人工编辑覆盖，不更新 generatedAt（区别于 AI 再生成）。 */
    public void manualEdit(String checklistJson, String goalsJson) {
        if (checklistJson != null) {
            this.checklistJson = checklistJson;
        }
        if (goalsJson != null) {
            this.goalsJson = goalsJson;
        }
        this.updatedAt = Instant.now();
    }

    public String getId() {
        return id;
    }

    public String getApplicationId() {
        return applicationId;
    }

    public String getChecklistJson() {
        return checklistJson;
    }

    public String getGoalsJson() {
        return goalsJson;
    }

    public Instant getGeneratedAt() {
        return generatedAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
