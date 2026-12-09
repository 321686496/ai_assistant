package com.aiinterview.v2.payment.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 下单入参：兼容旧版 plan_code 字段。
 */
public record CreateOrderRequest(@NotBlank @Size(max = 32) @JsonAlias("plan_code") String planCode) {
}
