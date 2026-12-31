package com.aiinterview.v2.admin.dto;

import java.time.Instant;

/**
 * 用户档案视图，字段与 user-service 的 ProfileView 保持一致。
 */
public record ProfileView(String id, String email, String nickname, String plan, Instant planExpiresAt,
                          int quotaMinutes, int reportCredits, int resumeParseCredits, boolean active,
                          boolean admin, Instant createdAt) {
}
