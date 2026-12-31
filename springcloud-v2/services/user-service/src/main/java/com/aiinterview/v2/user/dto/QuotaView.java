package com.aiinterview.v2.user.dto;

import com.aiinterview.v2.user.entity.QuotaOperation;

/**
 * 额度余额视图：面试分钟、复盘/AI 次数、简历解析次数三池独立。
 */
public record QuotaView(int minutes, int reportCredits, int resumeParseCredits) {

    public static QuotaView of(QuotaOperation operation, int resumeParseCredits) {
        return new QuotaView(operation.getBalanceMinutes(), operation.getBalanceCredits(), resumeParseCredits);
    }
}
