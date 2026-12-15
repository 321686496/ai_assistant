package com.aiinterview.v2.admin.service;

import com.aiinterview.v2.admin.client.CareerAdminClient;
import com.aiinterview.v2.admin.client.InterviewAdminClient;
import com.aiinterview.v2.admin.client.PaymentAdminClient;
import com.aiinterview.v2.admin.client.UserAdminClient;
import com.aiinterview.v2.admin.dto.InterviewStats;
import com.aiinterview.v2.admin.dto.OverviewView;
import com.aiinterview.v2.admin.dto.ScenarioView;
import com.aiinterview.v2.common.api.ApiResponse;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 后台概览聚合：每个下游独立降级，任何一处失败都不影响整体响应。
 */
@Service
public class AdminOverviewService {

    private static final String UP = "UP";
    private static final String DOWN = "DOWN";

    private final UserAdminClient userAdminClient;
    private final InterviewAdminClient interviewAdminClient;
    private final PaymentAdminClient paymentAdminClient;
    private final CareerAdminClient careerAdminClient;

    public AdminOverviewService(UserAdminClient userAdminClient, InterviewAdminClient interviewAdminClient,
                                PaymentAdminClient paymentAdminClient, CareerAdminClient careerAdminClient) {
        this.userAdminClient = userAdminClient;
        this.interviewAdminClient = interviewAdminClient;
        this.paymentAdminClient = paymentAdminClient;
        this.careerAdminClient = careerAdminClient;
    }

    public OverviewView overview() {
        Map<String, String> services = new LinkedHashMap<>();

        long userCount = 0;
        long activeUsers = 0;
        try {
            Map<String, Object> stats = data(userAdminClient.stats());
            userCount = number(stats, "totalUsers");
            activeUsers = number(stats, "activeUsers");
            services.put("user", UP);
        } catch (Exception e) {
            services.put("user", DOWN);
        }

        long interviewCount = 0;
        long finishedInterviews = 0;
        try {
            InterviewStats stats = data(interviewAdminClient.stats());
            if (stats != null) {
                interviewCount = stats.totalInterviews();
                finishedInterviews = stats.finishedInterviews();
            }
            services.put("interview", UP);
        } catch (Exception e) {
            services.put("interview", DOWN);
        }

        long scenarioCount = 0;
        try {
            List<ScenarioView> scenarios = data(interviewAdminClient.scenarios());
            scenarioCount = scenarios == null ? 0 : scenarios.size();
            services.put("scenario", UP);
        } catch (Exception e) {
            services.put("scenario", DOWN);
        }

        long orderCount = 0;
        long revenueCents = 0;
        try {
            Map<String, Object> stats = data(paymentAdminClient.stats());
            orderCount = number(stats, "paidOrders");
            revenueCents = number(stats, "revenueCents");
            services.put("payment", UP);
        } catch (Exception e) {
            services.put("payment", DOWN);
        }

        // 报表统计接口暂未提供，对应数值保持 0 并标记 DOWN。
        services.put("report", DOWN);

        // 管道统计不参与概览数值，仅用于标记 career-service 可用性。
        try {
            data(careerAdminClient.stats());
            services.put("career", UP);
        } catch (Exception e) {
            services.put("career", DOWN);
        }

        return new OverviewView(userCount, activeUsers, interviewCount, finishedInterviews,
                0, orderCount, revenueCents, scenarioCount, "AVAILABLE", Instant.now(), services);
    }

    private static <T> T data(ApiResponse<T> response) {
        return response == null ? null : response.data();
    }

    private static long number(Map<String, Object> stats, String key) {
        Object value = stats == null ? null : stats.get(key);
        return value instanceof Number number ? number.longValue() : 0;
    }
}
