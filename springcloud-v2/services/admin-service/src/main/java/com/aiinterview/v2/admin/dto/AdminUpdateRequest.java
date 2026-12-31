package com.aiinterview.v2.admin.dto;

/**
 * 管理端用户更新请求，字段与 user-service 的 AdminUpdateRequest 保持一致。
 */
public record AdminUpdateRequest(String plan, Integer durationDays, Integer quotaMinutes,
                                 Integer reportCredits, Integer resumeParseCredits, Boolean active) {
}
