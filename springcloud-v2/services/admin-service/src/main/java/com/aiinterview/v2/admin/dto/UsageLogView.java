package com.aiinterview.v2.admin.dto;

import java.time.Instant;

/**
 * 用量流水视图，字段与 user-service 的 UsageLogView 保持一致。
 */
public record UsageLogView(String id, String userId, String kind, int minutes, int credits,
                           int balanceMinutes, int balanceCredits, int resumeCredits, int balanceResumeCredits,
                           String refId, String note, Instant createdAt) {
}
