package com.aiinterview.v2.admin.service;

import com.aiinterview.v2.admin.client.CareerAdminClient;
import com.aiinterview.v2.admin.client.InterviewAdminClient;
import com.aiinterview.v2.admin.client.PaymentAdminClient;
import com.aiinterview.v2.admin.client.ReportAdminClient;
import com.aiinterview.v2.admin.client.UserAdminClient;
import com.aiinterview.v2.admin.dto.InterviewStats;
import com.aiinterview.v2.admin.dto.OverviewView;
import com.aiinterview.v2.admin.dto.ScenarioView;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.api.DailyPaymentStats;
import com.aiinterview.v2.common.error.BusinessException;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 概览聚合的降级与正常聚合逻辑，不依赖数据库与网络。
 */
class AdminOverviewServiceTest {

    private final UserAdminClient userAdminClient = mock(UserAdminClient.class);
    private final InterviewAdminClient interviewAdminClient = mock(InterviewAdminClient.class);
    private final PaymentAdminClient paymentAdminClient = mock(PaymentAdminClient.class);
    private final CareerAdminClient careerAdminClient = mock(CareerAdminClient.class);
    private final ReportAdminClient reportAdminClient = mock(ReportAdminClient.class);
    private final AdminOverviewService service =
            new AdminOverviewService(userAdminClient, interviewAdminClient, paymentAdminClient, careerAdminClient, reportAdminClient);

    @Test
    void downstreamFailureDegradesToZeroAndMarksDown() {
        when(userAdminClient.stats()).thenThrow(new RuntimeException("user-service down"));
        when(interviewAdminClient.stats()).thenThrow(new RuntimeException("interview-service down"));
        when(interviewAdminClient.scenarios()).thenThrow(new RuntimeException("interview-service down"));
        when(paymentAdminClient.stats()).thenThrow(new RuntimeException("payment-service down"));
        when(careerAdminClient.stats()).thenThrow(new RuntimeException("career-service down"));

        OverviewView view = service.overview();

        assertEquals(0, view.userCount());
        assertEquals(0, view.activeUsers());
        assertEquals(0, view.interviewCount());
        assertEquals(0, view.finishedInterviews());
        assertEquals(0, view.scenarioCount());
        assertEquals("DOWN", view.services().get("user"));
        assertEquals("DOWN", view.services().get("interview"));
        assertEquals("DOWN", view.services().get("scenario"));
        assertEquals("DOWN", view.services().get("payment"));
        assertEquals("DOWN", view.services().get("career"));
        assertEquals(0, view.orderCount());
        assertEquals("AVAILABLE", view.serviceStatus());
        assertNotNull(view.checkedAt());
    }

    @Test
    void aggregatesAvailableDownstreamStats() {
        when(userAdminClient.stats())
                .thenReturn(ApiResponse.<Map<String, Object>>ok(Map.of("totalUsers", 12, "activeUsers", 7)));
        when(interviewAdminClient.stats()).thenReturn(ApiResponse.ok(new InterviewStats(30, 20, 3, 900)));
        when(interviewAdminClient.scenarios()).thenReturn(ApiResponse.<List<ScenarioView>>ok(List.of()));
        when(paymentAdminClient.stats()).thenReturn(ApiResponse.<Map<String, Object>>ok(
                Map.of("paidOrders", 4, "revenueCents", 15600)));
        when(careerAdminClient.stats()).thenReturn(ApiResponse.<Map<String, Object>>ok(Map.of("totalApplications", 5)));

        OverviewView view = service.overview();

        assertEquals(12, view.userCount());
        assertEquals(7, view.activeUsers());
        assertEquals(30, view.interviewCount());
        assertEquals(20, view.finishedInterviews());
        assertEquals(4, view.orderCount());
        assertEquals(15600, view.revenueCents());
        assertEquals(0, view.scenarioCount());
        assertEquals("UP", view.services().get("user"));
        assertEquals("UP", view.services().get("interview"));
        assertEquals("UP", view.services().get("scenario"));
        assertEquals("UP", view.services().get("payment"));
        assertEquals("UP", view.services().get("career"));
        assertEquals(3L, view.activeInterviews());
        assertEquals(900L, view.interviewMinutes());
        assertEquals(0L, view.activeScenarios());
        assertEquals("DOWN", view.services().get("report"));
    }

    @Test
    void distinguishesReadyReportsFromPendingAndFailed() {
        when(reportAdminClient.stats()).thenReturn(ApiResponse.ok(Map.of("ready", 12L, "pending", 2L, "failed", 1L)));
        OverviewView view = service.overview();
        assertEquals(12, view.reportCount());
        assertEquals(2L, view.pendingReports());
        assertEquals(1L, view.failedReports());
        assertEquals("UP", view.services().get("report"));
    }

    @Test
    void alignsDailySeriesInShanghaiAndDoesNotReplaceFailedSourcesWithZero() {
        ZoneId shanghai = ZoneId.of("Asia/Shanghai");
        when(userAdminClient.daily(anyString(), anyString())).thenAnswer(call -> {
            String start = call.getArgument(0);
            String end = call.getArgument(1);
            LocalDate firstDay = Instant.parse(start).atZone(shanghai).toLocalDate();
            assertEquals(firstDay.atStartOfDay(shanghai).toInstant(), Instant.parse(start));
            assertEquals(firstDay.plusDays(6), Instant.parse(end).atZone(shanghai).toLocalDate());
            return ApiResponse.ok(Map.of(firstDay.toString(), 3L));
        });
        when(interviewAdminClient.daily(anyString(), anyString())).thenThrow(new IllegalStateException());
        when(paymentAdminClient.daily(anyString(), anyString())).thenAnswer(call -> {
            String end = call.getArgument(1);
            String paidDay = Instant.parse(end).atZone(shanghai).toLocalDate().toString();
            return ApiResponse.ok(Map.of(paidDay, new DailyPaymentStats(2, 7800)));
        });

        var view = service.trends(7);
        assertEquals(7, view.dates().size());
        assertEquals(List.of(3L, 0L, 0L, 0L, 0L, 0L, 0L), view.series().get("registrations"));
        assertFalse(view.series().containsKey("interviews"));
        assertEquals(List.of(0L, 0L, 0L, 0L, 0L, 0L, 2L), view.series().get("paidOrders"));
        assertEquals(7800L, view.series().get("revenueCents").getLast());
        assertThrows(BusinessException.class, () -> service.trends(31));
    }
}
