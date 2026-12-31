package com.aiinterview.v2.admin.dto;

import java.time.Instant;
import java.util.Map;

/**
 * 后台概览：下游不可用时对应数值降级为 0，并在 services 中标记 DOWN。
 */
public record OverviewView(long userCount, long activeUsers, long interviewCount, long finishedInterviews,
                           long reportCount, long orderCount, long revenueCents, long scenarioCount,
                           String serviceStatus, Instant checkedAt, Map<String, String> services,
                           Long activeInterviews, Long interviewMinutes, Long activeScenarios,
                           Long debitedMinutes, Long debitedCredits, Long totalOrders, Long pendingOrders,
                           Long cancelledOrders, Long pendingReports, Long failedReports) {
}
