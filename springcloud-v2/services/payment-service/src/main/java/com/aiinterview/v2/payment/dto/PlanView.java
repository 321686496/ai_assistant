package com.aiinterview.v2.payment.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * 套餐视图：默认输出 camelCase，同时提供 snake_case 别名兼容 Web/Flutter 旧契约。
 */
public record PlanView(String code, String name, String description, int priceCents, int durationDays,
                       int quotaMinutes, int reportCredits, int resumeParseCredits, List<String> features,
                       String featuresJson) {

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
}
