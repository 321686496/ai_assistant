package com.aiinterview.v2.payment.controller;

import com.aiinterview.v2.common.api.ApiPaths;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.security.UserContext;
import com.aiinterview.v2.payment.dto.CallbackRequest;
import com.aiinterview.v2.payment.dto.CreateOrderRequest;
import com.aiinterview.v2.payment.dto.OrderView;
import com.aiinterview.v2.payment.dto.PlanView;
import com.aiinterview.v2.payment.service.PaymentService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 支付对外接口：套餐列表、下单、订单查询与支付回调。
 */
@RestController
@RequestMapping(ApiPaths.PAYMENTS)
public class PaymentController {

    private final PaymentService paymentService;

    public PaymentController(PaymentService paymentService) {
        this.paymentService = paymentService;
    }

    @GetMapping("/plans")
    public ApiResponse<List<PlanView>> plans() {
        return ApiResponse.ok(paymentService.plans());
    }

    @PostMapping("/orders")
    public ApiResponse<OrderView> createOrder(@Valid @RequestBody CreateOrderRequest request) {
        return ApiResponse.ok(paymentService.createOrder(UserContext.requireUserId(), request.planCode()));
    }

    @GetMapping("/orders")
    public ApiResponse<List<OrderView>> orders() {
        return ApiResponse.ok(paymentService.orders(UserContext.requireUserId()));
    }

    @GetMapping("/orders/{id}")
    public ApiResponse<OrderView> order(@PathVariable String id) {
        return ApiResponse.ok(paymentService.order(UserContext.requireUserId(), id));
    }

    /**
     * 支付异步通知：dummy 渠道直接视为支付成功，回调路径在网关白名单内。
     */
    @PostMapping("/callbacks/{provider}")
    public ApiResponse<Map<String, Object>> callback(@PathVariable String provider,
                                                     @RequestBody(required = false) CallbackRequest request) {
        CallbackRequest body = request == null ? new CallbackRequest(null, null) : request;
        PaymentService.CallbackResult result = paymentService.callback(provider, body.orderId(),
                body.amountCents(), String.valueOf(body.orderId()));
        return ApiResponse.ok(Map.of("ok", result.ok(), "duplicate", result.duplicate()));
    }
}
