package com.aiinterview.v2.user.dto;

import com.aiinterview.v2.user.entity.UsageLog;

import java.time.Instant;

public record UsageLogView(String id, String userId, String kind, int minutes, int credits,
                           int balanceMinutes, int balanceCredits, int resumeCredits, int balanceResumeCredits,
                           String refId, String note, Instant createdAt) {

    public static UsageLogView of(UsageLog log) {
        return new UsageLogView(log.getId(), log.getUserId(), log.getKind(), log.getMinutes(), log.getCredits(),
                log.getBalanceMinutes(), log.getBalanceCredits(), log.getResumeCredits(),
                log.getBalanceResumeCredits(), log.getRefId(), log.getNote(), log.getCreatedAt());
    }
}
