package com.aiinterview.v2.payment.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;

/**
 * 订单视图：payUrl 在占位通道下为空串，由前端跳转本地 /pay/dummy 收银台。
 */
public record OrderView(String id, String planCode, int amountCents, String status, String provider,
                        String payUrl, Instant createdAt, Instant paidAt) {

    @JsonProperty("plan_code")
    public String planCodeSnake() {
        return planCode;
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
}
