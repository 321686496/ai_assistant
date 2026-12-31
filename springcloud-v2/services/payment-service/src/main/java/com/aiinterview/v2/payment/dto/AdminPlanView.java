package com.aiinterview.v2.payment.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * 后台套餐视图：包含上下架状态与排序，同时兼容 snake_case。
 */
public record AdminPlanView(String code, String name, String description, int priceCents, int durationDays,
                            int quotaMinutes, int reportCredits, int resumeParseCredits, List<String> features,
                            boolean active, int sort) {

    @JsonProperty("price_cents")
    public int priceCentsSnake() {
        return priceCents;
    }

    @JsonProperty("duration_days")
    public int durationDaysSnake() {
        return durationDays;
    }

    @JsonProperty("quota_minutes")
    public int quotaMinutesSnake() {
        return quotaMinutes;
    }

    @JsonProperty("report_credits")
    public int reportCreditsSnake() {
        return reportCredits;
    }

    @JsonProperty("resume_parse_credits")
    public int resumeParseCreditsSnake() {
        return resumeParseCredits;
    }

    @JsonProperty("is_active")
    public boolean activeSnake() {
        return active;
    }
}
