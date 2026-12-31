package com.aiinterview.v2.user.dto;

import com.aiinterview.v2.user.entity.QuotaOperation;

/**
 * AI 动作扣减结果：credits 为本次受影响余额池扣减/返还后的剩余次数
 * （简历解析为 resumeParseCredits 池，其余 AI 动作为 reportCredits 池）。
 */
public record AiQuotaView(int credits, String quotaKey) {

    public static AiQuotaView of(QuotaOperation operation, String quotaKey) {
        return new AiQuotaView(operation.getBalanceCredits(), quotaKey);
    }
}
