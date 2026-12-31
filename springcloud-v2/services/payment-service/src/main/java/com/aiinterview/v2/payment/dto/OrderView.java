package com.aiinterview.v2.payment.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;

/**
 * 订单视图：payUrl 在占位通道下为空串，由前端跳转本地 /pay/dummy 收银台。
 * 套餐名称与权益为下单时的快照，历史订单不随套餐后续修改而变化。
 */
public record OrderView(String id, String planCode, int amountCents, String status, String provider,
                        String payUrl, Instant createdAt, Instant paidAt, String planName, int durationDays,
                        int quotaMinutes, int reportCredits, int resumeParseCredits) {

    @JsonProperty("plan_code")
    public String planCodeSnake() {
        return planCode;
    }

    @JsonProperty("plan_name")
    public String planNameSnake() {
        return planName;
    }

    @JsonProperty("amount_cents")
    public int amountCentsSnake() {
        return amountCents;
    }

    @JsonProperty("pay_url")
    public String payUrlSnake() {
        return payUrl;
    }

    @JsonProperty("created_at")
    public Instant createdAtSnake() {
        return createdAt;
    }

    @JsonProperty("paid_at")
    public Instant paidAtSnake() {
        return paidAt;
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
