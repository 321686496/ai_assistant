package com.aiinterview.v2.auth.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;

/**
 * 登录后返回给客户端的账户视图，合并了 user-service 中的套餐与额度信息。
 * 同时输出 camelCase 与 snake_case 别名，兼容 Web 与 Android 两套客户端。
 * 余额分为面试时长、复盘/AI 次数、简历解析次数三个独立池。
 */
public record UserView(String id, String email, String nickname, String role, String plan,
                       Instant planExpiresAt, int quotaMinutes, int reportCredits, int resumeParseCredits,
                       boolean isAdmin) {

    public static UserView basic(String id, String email, String nickname, String role) {
        return new UserView(id, email, nickname, role, "free", null, 0, 0, 0, false);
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

    @JsonProperty("is_admin")
    public boolean isAdminSnake() {
        return isAdmin;
    }

    @JsonProperty("plan_expires_at")
    public Instant planExpiresAtSnake() {
        return planExpiresAt;
    }
}
