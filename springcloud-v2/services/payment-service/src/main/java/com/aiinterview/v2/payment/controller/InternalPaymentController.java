package com.aiinterview.v2.payment.controller;

import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.api.DailyPaymentStats;
import com.aiinterview.v2.payment.dto.AdminPlanCommand;
import com.aiinterview.v2.payment.dto.AdminPlanView;
import com.aiinterview.v2.payment.dto.ToggleActiveRequest;
import com.aiinterview.v2.payment.service.PaymentService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * 仅供服务间调用（admin-service），需携带 X-Internal-Token。
 */
@RestController
@RequestMapping("/internal/payments")
public class InternalPaymentController {

    private final PaymentService paymentService;

    public InternalPaymentController(PaymentService paymentService) {
        this.paymentService = paymentService;
    }

    @GetMapping("/stats")
    public ApiResponse<Map<String, Object>> stats() {
        return ApiResponse.ok(paymentService.stats());
    }

    @GetMapping("/stats/daily")
    public ApiResponse<Map<String, DailyPaymentStats>> daily(@RequestParam Instant start, @RequestParam Instant end) {
        return ApiResponse.ok(paymentService.dailyPayments(start, end));
    }

    @GetMapping("/plans")
    public ApiResponse<List<AdminPlanView>> plans() {
        return ApiResponse.ok(paymentService.adminPlans());
    }

    @PutMapping("/plans/{code}")
    public ApiResponse<AdminPlanView> savePlan(@PathVariable String code,
                                               @Valid @RequestBody AdminPlanCommand command) {
        return ApiResponse.ok(paymentService.upsertPlan(code, command));
    }

    @PatchMapping("/plans/{code}/active")
    public ApiResponse<AdminPlanView> toggle(@PathVariable String code,
                                             @RequestBody ToggleActiveRequest request) {
        return ApiResponse.ok(paymentService.setPlanActive(code, Boolean.TRUE.equals(request.active())));
    }
}
