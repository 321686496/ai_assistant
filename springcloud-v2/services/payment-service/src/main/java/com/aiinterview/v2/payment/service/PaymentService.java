package com.aiinterview.v2.payment.service;

import com.aiinterview.v2.common.api.DailyPaymentStats;
import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.payment.client.UserClient;
import com.aiinterview.v2.payment.dto.AdminPlanCommand;
import com.aiinterview.v2.payment.dto.AdminPlanView;
import com.aiinterview.v2.payment.dto.OrderView;
import com.aiinterview.v2.payment.dto.PlanView;
import com.aiinterview.v2.payment.entity.CallbackEvent;
import com.aiinterview.v2.payment.entity.Order;
import com.aiinterview.v2.payment.entity.Plan;
import com.aiinterview.v2.payment.repository.CallbackEventRepository;
import com.aiinterview.v2.payment.repository.OrderRepository;
import com.aiinterview.v2.payment.repository.PlanRepository;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 支付核心逻辑：套餐、下单、订单查询与回调发放权益。
 */
@Service
public class PaymentService {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final PlanRepository planRepository;
    private final OrderRepository orderRepository;
    private final CallbackEventRepository callbackEventRepository;
    private final UserClient userClient;
    private final String channel;

    public PaymentService(PlanRepository planRepository, OrderRepository orderRepository,
                          CallbackEventRepository callbackEventRepository, UserClient userClient,
                          @Value("${ai.payment.channel:dummy}") String channel) {
        this.planRepository = planRepository;
        this.orderRepository = orderRepository;
        this.callbackEventRepository = callbackEventRepository;
        this.userClient = userClient;
        this.channel = channel;
    }

    @Transactional(readOnly = true)
    public List<PlanView> plans() {
        return planRepository.findByActiveTrueOrderBySortAsc().stream().map(PaymentService::toView).toList();
    }

    @Transactional
    public OrderView createOrder(String userId, String planCode) {
        Plan plan = planRepository.findById(planCode)
                .filter(Plan::isActive)
                .orElseThrow(() -> BusinessException.notFound("PLAN_NOT_FOUND", "会员方案不存在"));
        Order order = Order.pending(UUID.randomUUID().toString(), userId, plan.getCode(), plan.getPriceCents(), channel);
        order.snapshotPlan(plan.getName(), plan.getDurationDays(), plan.getQuotaMinutes(),
                plan.getReportCredits(), plan.getResumeParseCredits());
        orderRepository.save(order);
        return toView(order, plan);
    }

    @Transactional(readOnly = true)
    public List<OrderView> orders(String userId) {
        List<Order> list = orderRepository.findByUserIdOrderByCreatedAtDesc(userId);
        Set<String> planCodes = list.stream().map(Order::getPlanCode).collect(Collectors.toSet());
        Map<String, Plan> plans = planRepository.findAllById(planCodes).stream()
                .collect(Collectors.toMap(Plan::getCode, Function.identity()));
        return list.stream().map(order -> toView(order, plans.get(order.getPlanCode()))).toList();
    }

    @Transactional(readOnly = true)
    public OrderView order(String userId, String orderId) {
        Order order = orderRepository.findById(orderId)
                .filter(item -> item.getUserId().equals(userId))
                .orElseThrow(() -> BusinessException.notFound("ORDER_NOT_FOUND", "订单不存在"));
        return toView(order, planRepository.findById(order.getPlanCode()).orElse(null));
    }

    /**
     * 处理支付回调：金额校验 + 事件幂等 + 调用用户服务发放权益。
     */
    @Transactional
    public CallbackResult callback(String provider, String orderId, Integer amountCents, String payload) {
        if (!channel.equalsIgnoreCase(provider)) {
            throw BusinessException.badRequest("PROVIDER_MISMATCH", "支付通道不匹配");
        }
        if (orderId == null || orderId.isBlank()) {
            throw BusinessException.badRequest("ORDER_ID_REQUIRED", "缺少订单号");
        }
        Order order = orderRepository.findForUpdate(orderId)
                .orElseThrow(() -> BusinessException.notFound("ORDER_NOT_FOUND", "订单不存在"));
        if (OrderStateMachine.PAID.equals(order.getStatus())) {
            return CallbackResult.alreadyPaid();
        }
        if (OrderStateMachine.CANCELLED.equals(order.getStatus())) {
            throw BusinessException.badRequest("ORDER_CANCELLED", "订单已取消");
        }
        Plan plan = planRepository.findById(order.getPlanCode())
                .orElseThrow(() -> new BusinessException(500, "PLAN_MISSING", "套餐数据缺失"));
        if (amountCents != null && amountCents > 0 && amountCents != order.getAmountCents()) {
            throw BusinessException.badRequest("AMOUNT_MISMATCH", "金额不一致");
        }
        // event_id 即 orderId，插入成功才获得处理权；重复回调直接按已处理返回。
        if (callbackEventRepository.existsById(orderId)) {
            return CallbackResult.alreadyPaid();
        }
        CallbackEvent event = new CallbackEvent(orderId, orderId, provider, payload);
        callbackEventRepository.saveAndFlush(event);

        // 优先按订单快照发放；存量订单无快照时回退到当前套餐权益。
        int durationDays = order.getDurationDays() == null ? plan.getDurationDays() : order.getDurationDays();
        int minutes = order.getQuotaMinutes() == null ? plan.getQuotaMinutes() : order.getQuotaMinutes();
        int credits = order.getReportCredits() == null ? plan.getReportCredits() : order.getReportCredits();
        int resumeParseCredits = order.getResumeParseCredits() == null
                ? plan.getResumeParseCredits() : order.getResumeParseCredits();
        userClient.grant(order.getUserId(), new UserClient.GrantCommand(order.getUserId(), plan.getCode(),
                durationDays, minutes, credits, resumeParseCredits, order.getId()));

        order.markPaid();
        order.assignGrantRef(order.getId());
        orderRepository.save(order);
        event.markProcessed();
        callbackEventRepository.save(event);
        return CallbackResult.success();
    }

    @Transactional(readOnly = true)
    public Map<String, Object> stats() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("paidOrders", orderRepository.countByStatus(OrderStateMachine.PAID));
        result.put("revenueCents", orderRepository.sumAmountCentsByStatus(OrderStateMachine.PAID));
        result.put("totalOrders", orderRepository.count());
        result.put("pendingOrders", orderRepository.countByStatus(OrderStateMachine.PENDING));
        result.put("cancelledOrders", orderRepository.countByStatus(OrderStateMachine.CANCELLED));
        return result;
    }

    @Transactional(readOnly = true)
    public Map<String, DailyPaymentStats> dailyPayments(Instant start, Instant end) {
        Map<String, DailyPaymentStats> result = new LinkedHashMap<>();
        orderRepository.dailyPayments(OrderStateMachine.PAID, start, end).forEach(row -> result.put((String) row[0],
                new DailyPaymentStats(((Number) row[1]).longValue(), ((Number) row[2]).longValue())));
        return result;
    }

    @Transactional(readOnly = true)
    public List<AdminPlanView> adminPlans() {
        return planRepository.findAll().stream()
                .sorted((a, b) -> Integer.compare(a.getSort(), b.getSort()))
                .map(PaymentService::toAdminView)
                .toList();
    }

    /**
     * 后台保存套餐：code 已存在则更新，否则新建并默认上架。
     */
    @Transactional
    public AdminPlanView upsertPlan(String code, AdminPlanCommand command) {
        String targetCode = code == null || code.isBlank() ? command.code() : code;
        if (targetCode == null || targetCode.isBlank()) {
            throw BusinessException.badRequest("PLAN_CODE_REQUIRED", "缺少方案 code");
        }
        String name = command.name();
        String description = command.description() == null ? "" : command.description();
        int priceCents = command.priceCents() == null ? 0 : command.priceCents();
        int durationDays = command.durationDays() == null ? 30 : command.durationDays();
        int quotaMinutes = command.quotaMinutes() == null ? 0 : command.quotaMinutes();
        int reportCredits = command.reportCredits() == null ? 0 : command.reportCredits();
        int sort = command.sort() == null ? 0 : command.sort();
        String featuresJson = toJson(command.features());
        boolean active = command.active() == null || command.active();

        Plan plan = planRepository.findById(targetCode).orElse(null);
        // 未传简历解析次数的旧客户端更新套餐时保留原值，避免误清零。
        int resumeParseCredits = command.resumeParseCredits() == null
                ? (plan == null ? 0 : plan.getResumeParseCredits()) : command.resumeParseCredits();
        if (plan == null) {
            plan = Plan.create(targetCode, name, description, priceCents, durationDays, quotaMinutes,
                    reportCredits, resumeParseCredits, featuresJson, sort);
            plan.setActive(active);
        } else {
            plan.update(name, description, priceCents, durationDays, quotaMinutes, reportCredits,
                    resumeParseCredits, featuresJson, sort, active);
        }
        planRepository.save(plan);
        return toAdminView(plan);
    }

    @Transactional
    public AdminPlanView setPlanActive(String code, boolean active) {
        Plan plan = planRepository.findById(code)
                .orElseThrow(() -> BusinessException.notFound("PLAN_NOT_FOUND", "会员方案不存在"));
        plan.setActive(active);
        planRepository.save(plan);
        return toAdminView(plan);
    }

    private static PlanView toView(Plan plan) {
        return new PlanView(plan.getCode(), plan.getName(), plan.getDescription(), plan.getPriceCents(),
                plan.getDurationDays(), plan.getQuotaMinutes(), plan.getReportCredits(),
                plan.getResumeParseCredits(), parseFeatures(plan.getFeaturesJson()), plan.getFeaturesJson());
    }

    private static OrderView toView(Order order, Plan plan) {
        String planName = order.getPlanName() == null || order.getPlanName().isBlank()
                ? (plan == null ? order.getPlanCode() : plan.getName()) : order.getPlanName();
        int durationDays = order.getDurationDays() == null
                ? (plan == null ? 0 : plan.getDurationDays()) : order.getDurationDays();
        int quotaMinutes = order.getQuotaMinutes() == null
                ? (plan == null ? 0 : plan.getQuotaMinutes()) : order.getQuotaMinutes();
        int reportCredits = order.getReportCredits() == null
                ? (plan == null ? 0 : plan.getReportCredits()) : order.getReportCredits();
        int resumeParseCredits = order.getResumeParseCredits() == null
                ? (plan == null ? 0 : plan.getResumeParseCredits()) : order.getResumeParseCredits();
        return new OrderView(order.getId(), order.getPlanCode(), order.getAmountCents(), order.getStatus(),
                order.getChannel(), "", order.getCreatedAt(), order.getPaidAt(), planName, durationDays,
                quotaMinutes, reportCredits, resumeParseCredits);
    }

    private static AdminPlanView toAdminView(Plan plan) {
        return new AdminPlanView(plan.getCode(), plan.getName(), plan.getDescription(), plan.getPriceCents(),
                plan.getDurationDays(), plan.getQuotaMinutes(), plan.getReportCredits(),
                plan.getResumeParseCredits(), parseFeatures(plan.getFeaturesJson()), plan.isActive(),
                plan.getSort());
    }

    private static String toJson(List<String> features) {
        try {
            return JSON.writeValueAsString(features == null ? List.of() : features);
        } catch (Exception e) {
            return "[]";
        }
    }

    private static List<String> parseFeatures(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        try {
            return JSON.readValue(raw, new TypeReference<List<String>>() {
            });
        } catch (Exception e) {
            return List.of();
        }
    }

    public record CallbackResult(boolean ok, boolean duplicate) {

        public static CallbackResult success() {
            return new CallbackResult(true, false);
        }

        public static CallbackResult alreadyPaid() {
            return new CallbackResult(true, true);
        }
    }
}
