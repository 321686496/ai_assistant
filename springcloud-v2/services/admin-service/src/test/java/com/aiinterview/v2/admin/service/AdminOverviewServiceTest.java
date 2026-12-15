package com.aiinterview.v2.admin.service;

import com.aiinterview.v2.admin.client.CareerAdminClient;
import com.aiinterview.v2.admin.client.InterviewAdminClient;
import com.aiinterview.v2.admin.client.PaymentAdminClient;
import com.aiinterview.v2.admin.client.UserAdminClient;
import com.aiinterview.v2.admin.dto.InterviewStats;
import com.aiinterview.v2.admin.dto.OverviewView;
import com.aiinterview.v2.admin.dto.ScenarioView;
import com.aiinterview.v2.common.api.ApiResponse;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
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
    private final AdminOverviewService service =
            new AdminOverviewService(userAdminClient, interviewAdminClient, paymentAdminClient, careerAdminClient);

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
    }
}
