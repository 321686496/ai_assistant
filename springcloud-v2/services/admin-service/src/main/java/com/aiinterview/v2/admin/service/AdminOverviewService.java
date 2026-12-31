package com.aiinterview.v2.admin.service;

import com.aiinterview.v2.admin.client.CareerAdminClient;
import com.aiinterview.v2.admin.client.InterviewAdminClient;
import com.aiinterview.v2.admin.client.PaymentAdminClient;
import com.aiinterview.v2.admin.client.ReportAdminClient;
import com.aiinterview.v2.admin.client.UserAdminClient;
import com.aiinterview.v2.admin.dto.AdminTrendsView;
import com.aiinterview.v2.admin.dto.InterviewStats;
import com.aiinterview.v2.admin.dto.OverviewView;
import com.aiinterview.v2.admin.dto.ScenarioView;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.api.DailyPaymentStats;
import com.aiinterview.v2.common.error.BusinessException;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/** 每个下游独立降级；统计日使用北京时间。 */
@Service
public class AdminOverviewService {
    private static final ZoneId STAT_ZONE = ZoneId.of("Asia/Shanghai");

    private final UserAdminClient userAdminClient;
    private final InterviewAdminClient interviewAdminClient;
    private final PaymentAdminClient paymentAdminClient;
    private final CareerAdminClient careerAdminClient;
    private final ReportAdminClient reportAdminClient;

    public AdminOverviewService(UserAdminClient userAdminClient, InterviewAdminClient interviewAdminClient,
                                PaymentAdminClient paymentAdminClient, CareerAdminClient careerAdminClient,
                                ReportAdminClient reportAdminClient) {
        this.userAdminClient = userAdminClient;
        this.interviewAdminClient = interviewAdminClient;
        this.paymentAdminClient = paymentAdminClient;
        this.careerAdminClient = careerAdminClient;
        this.reportAdminClient = reportAdminClient;
    }

    public OverviewView overview() {
        Map<String, String> services = new LinkedHashMap<>();
        Map<String, Object> users = load(services, "user", userAdminClient::stats);
        InterviewStats interviews = load(services, "interview", interviewAdminClient::stats);
        List<ScenarioView> scenarios = load(services, "scenario", interviewAdminClient::scenarios);
        Map<String, Object> payments = load(services, "payment", paymentAdminClient::stats);
        Map<String, Long> reports = load(services, "report", reportAdminClient::stats);
        load(services, "career", careerAdminClient::stats);

        return new OverviewView(orZero(number(users, "totalUsers")), orZero(number(users, "activeUsers")),
                interviews == null ? 0 : interviews.totalInterviews(), interviews == null ? 0 : interviews.finishedInterviews(),
                orZero(number(reports, "ready")), orZero(number(payments, "paidOrders")), orZero(number(payments, "revenueCents")),
                scenarios == null ? 0 : scenarios.size(), "AVAILABLE", Instant.now(), services,
                interviews == null ? null : interviews.activeInterviews(), interviews == null ? null : interviews.totalMinutes(),
                scenarios == null ? null : scenarios.stream().filter(ScenarioView::active).count(),
                number(users, "debitedMinutes"), number(users, "debitedCredits"), number(payments, "totalOrders"),
                number(payments, "pendingOrders"), number(payments, "cancelledOrders"),
                number(reports, "pending"), number(reports, "failed"));
    }

    public AdminTrendsView trends(int days) {
        if (days != 7 && days != 30 && days != 90) {
            throw BusinessException.badRequest("INVALID_STAT_DAYS", "统计区间须为 7、30 或 90 天");
        }
        Instant now = Instant.now();
        LocalDate today = now.atZone(STAT_ZONE).toLocalDate();
        LocalDate first = today.minusDays(days - 1L);
        List<LocalDate> dates = first.datesUntil(today.plusDays(1)).toList();
        String start = first.atStartOfDay(STAT_ZONE).toInstant().toString();
        String end = now.toString();
        Map<String, List<Long>> series = new LinkedHashMap<>();

        Map<String, Long> registrations = data(() -> userAdminClient.daily(start, end));
        Map<String, Long> interviews = data(() -> interviewAdminClient.daily(start, end));
        Map<String, DailyPaymentStats> payments = data(() -> paymentAdminClient.daily(start, end));
        if (registrations != null) series.put("registrations", aligned(dates, registrations));
        if (interviews != null) series.put("interviews", aligned(dates, interviews));
        if (payments != null) {
            DailyPaymentStats empty = new DailyPaymentStats(0, 0);
            series.put("paidOrders", dates.stream().map(day -> payments.getOrDefault(day.toString(), empty).paidOrders()).toList());
            series.put("revenueCents", dates.stream().map(day -> payments.getOrDefault(day.toString(), empty).revenueCents()).toList());
        }
        return new AdminTrendsView(dates, series);
    }

    private static List<Long> aligned(List<LocalDate> dates, Map<String, Long> values) {
        return dates.stream().map(day -> values.getOrDefault(day.toString(), 0L)).toList();
    }

    private static <T> T load(Map<String, String> services, String name, Supplier<ApiResponse<T>> call) {
        T result = data(call);
        services.put(name, result == null ? "DOWN" : "UP");
        return result;
    }

    private static <T> T data(Supplier<ApiResponse<T>> call) {
        try {
            ApiResponse<T> response = call.get();
            return response != null && response.success() ? response.data() : null;
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private static Long number(Map<String, ?> stats, String key) {
        Object value = stats == null ? null : stats.get(key);
        return value instanceof Number number ? number.longValue() : null;
    }

    private static long orZero(Long value) {
        return value == null ? 0 : value;
    }
}
