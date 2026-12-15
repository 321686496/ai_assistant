package com.aiinterview.v2.user.dto;

import com.aiinterview.v2.user.entity.QuotaOperation;

/**
 * AI 动作扣减结果：credits 为扣减后剩余 credit 余额。
 */
public record AiQuotaView(int credits, String quotaKey) {

    public static AiQuotaView of(QuotaOperation operation, String quotaKey) {
        return new AiQuotaView(operation.getBalanceCredits(), quotaKey);
    }
}
