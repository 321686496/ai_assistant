package com.aiinterview.v2.user.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * AI 动作幂等扣减请求：quotaKey 必须属于 common 模块 QuotaKeys.ALL，每次固定扣 1 credit。
 */
public record AiDebitRequest(
        @NotBlank @Size(max = 96) String operationId,
        @NotBlank String quotaKey,
        @Size(max = 255) String note) {
}
