package com.aiinterview.v2.user.dto;

public record AdminUpdateRequest(String plan, Integer durationDays, Integer quotaMinutes,
                                 Integer reportCredits, Integer resumeParseCredits, Boolean active) {
}
