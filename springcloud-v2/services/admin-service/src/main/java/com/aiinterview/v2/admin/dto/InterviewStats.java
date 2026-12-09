package com.aiinterview.v2.admin.dto;

/**
 * 面试服务统计契约：由 interview-service 的 /internal/interviews/stats 返回。
 */
public record InterviewStats(long totalInterviews, long finishedInterviews,
                             long activeInterviews, long totalMinutes) {
}
