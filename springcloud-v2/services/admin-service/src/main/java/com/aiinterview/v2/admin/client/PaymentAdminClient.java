package com.aiinterview.v2.admin.client;

import com.aiinterview.v2.admin.dto.AdminPlanCommand;
import com.aiinterview.v2.admin.dto.AdminPlanView;
import com.aiinterview.v2.admin.dto.PlanToggleRequest;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.api.DailyPaymentStats;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;
import java.util.Map;

/**
 * payment-service 内部接口：概览统计与套餐运营。
 */
@FeignClient(name = "payment-service", path = "/internal/payments")
public interface PaymentAdminClient {

    @GetMapping("/stats")
    ApiResponse<Map<String, Object>> stats();

    @GetMapping("/stats/daily")
    ApiResponse<Map<String, DailyPaymentStats>> daily(@RequestParam("start") String start, @RequestParam("end") String end);

    @GetMapping("/plans")
    ApiResponse<List<AdminPlanView>> plans();

    @PutMapping("/plans/{code}")
    ApiResponse<AdminPlanView> savePlan(@PathVariable("code") String code, @RequestBody AdminPlanCommand command);

    @PatchMapping("/plans/{code}/active")
    ApiResponse<AdminPlanView> togglePlan(@PathVariable("code") String code,
                                          @RequestBody PlanToggleRequest request);
}
