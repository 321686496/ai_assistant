package com.aiinterview.v2.career.dto;

import com.aiinterview.v2.career.entity.OnboardingPlan;
import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;

/** 入职计划视图与编辑请求。 */
public final class OnboardingPlanDtos {

    private OnboardingPlanDtos() {
    }

    /** checklist/goals 任一为 null 表示该字段不修改（人工编辑覆盖，不刷新 generatedAt）。 */
    public record OnboardingPlanUpdateCommand(JsonNode checklist, JsonNode goals) {
    }

    public record OnboardingPlanView(String id, String applicationId, JsonNode checklist, JsonNode goals,
                                     Instant generatedAt, Instant updatedAt) {

        public static OnboardingPlanView of(OnboardingPlan plan, JsonNode checklist, JsonNode goals) {
            return new OnboardingPlanView(plan.getId(), plan.getApplicationId(), checklist, goals,
                    plan.getGeneratedAt(), plan.getUpdatedAt());
        }
    }
}
