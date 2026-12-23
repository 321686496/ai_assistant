package com.aiinterview.v2.career.service;

import com.aiinterview.v2.career.dto.OnboardingPlanDtos.OnboardingPlanUpdateCommand;
import com.aiinterview.v2.career.dto.OnboardingPlanDtos.OnboardingPlanView;
import com.aiinterview.v2.career.entity.Application;
import com.aiinterview.v2.career.entity.Offer;
import com.aiinterview.v2.career.entity.OnboardingPlan;
import com.aiinterview.v2.career.repository.OfferRepository;
import com.aiinterview.v2.career.repository.OnboardingPlanRepository;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.common.feign.client.AiCareerClient;
import com.aiinterview.v2.common.feign.client.AiCareerClient.OnboardingPlanCommand;
import com.aiinterview.v2.common.quota.QuotaKeys;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 入职计划：accept 触发生成（扣 onboardingPlan 配额、幂等）、查看、人工编辑覆盖。
 * AI 失败返回 generated=false 不抛 5xx（退款由 CareerAiGateway 处理）；配额不足 402 冒泡，
 * 由 OfferService.accept 侧降级为 onboardingPlanGenerated=false，不回滚 accept
 * （故本方法以 REQUIRES_NEW 独立事务运行，避免内层异常把外层 accept 事务标记为 rollback-only）。
 */
@Service
public class OnboardingPlanService {

    /** AI 侧未给出说明时的兜底话术。 */
    private static final String AI_UNAVAILABLE = "AI 服务暂不可用，可稍后重试";

    private final OnboardingPlanRepository plans;
    private final OfferRepository offers;
    private final ApplicationService applicationService;
    private final PositionService positionService;
    private final CareerAiGateway aiGateway;
    private final AiCareerClient aiCareerClient;
    private final ObjectMapper objectMapper;

    public OnboardingPlanService(OnboardingPlanRepository plans, OfferRepository offers,
                                 ApplicationService applicationService, PositionService positionService,
                                 CareerAiGateway aiGateway, AiCareerClient aiCareerClient,
                                 ObjectMapper objectMapper) {
        this.plans = plans;
        this.offers = offers;
        this.applicationService = applicationService;
        this.positionService = positionService;
        this.aiGateway = aiGateway;
        this.aiCareerClient = aiCareerClient;
        this.objectMapper = objectMapper;
    }

    /** accept 联动入口：已存在计划幂等返回（不重复扣配额）。 */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Map<String, Object> generate(String userId, String applicationId, String offerId) {
        Map<String, Object> body = new LinkedHashMap<>();
        OnboardingPlan existing = plans.findByApplicationId(applicationId).orElse(null);
        if (existing != null) {
            body.put("generated", true);
            body.put("plan", toView(existing));
            return body;
        }
        Application application = applicationService.requireOwned(userId, applicationId);
        Offer offer = offers.findById(offerId)
                .orElseThrow(() -> BusinessException.notFound("OFFER_NOT_FOUND", "Offer 不存在"));
        JsonNode positionAnalysis = positionService.analysisNode(userId, application.getPositionId());

        CareerAiGateway.AiCallResult result = aiGateway.call(userId, QuotaKeys.ONBOARDING_PLAN,
                "onboarding-plan", applicationId,
                "plan-" + applicationId, "入职计划生成",
                // operationId 固定为 career:onboarding-plan:{applicationId}:plan-{applicationId}：
                // 每个申请只可能扣一次计划配额，首次 AI 失败已退款，重试时 user-service 幂等表命中、不再重复扣费
                () -> unwrap(aiCareerClient.onboardingPlan(new OnboardingPlanCommand(userId, offerId,
                        offerPayload(offer), positionAnalysis))));

        if (result.generated() && result.payload() != null && !result.payload().isNull()) {
            String checklist = payloadField(result.payload(), "checklist", "[]");
            String goals = payloadField(result.payload(), "goals", "{}");
            OnboardingPlan plan = OnboardingPlan.create(UUID.randomUUID().toString(),
                    applicationId, checklist, goals);
            body.put("generated", true);
            body.put("plan", toView(plans.save(plan)));
        } else {
            body.put("generated", false);
            body.put("plan", null);
            body.put("error", result.error() == null ? AI_UNAVAILABLE : result.error());
        }
        return body;
    }

    /**
     * 入职计划页手动生成/重入口：applicationId 归属校验 → 取该申请最新未删除 Offer →
     * 扣 onboardingPlan 配额调用 AI → 落库/覆盖刷新 generatedAt。
     * AI 不可用仍 HTTP 200 返回 generated=false + error（额度由 CareerAiGateway 退款）。
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Map<String, Object> generateForApplication(String userId, String applicationId, String requestId) {
        Application application = applicationService.requireOwned(userId, applicationId);
        Offer offer = offers.findByApplicationIdAndDeletedFalseOrderByReceivedAtDesc(applicationId).stream()
                .findFirst()
                .orElseThrow(() -> BusinessException.notFound("OFFER_NOT_FOUND", "Offer 不存在"));
        JsonNode positionAnalysis = positionService.analysisNode(userId, application.getPositionId());
        CareerAiGateway.AiCallResult result = aiGateway.call(userId, QuotaKeys.ONBOARDING_PLAN,
                "onboarding-plan", applicationId, requestId, "入职计划生成",
                () -> unwrap(aiCareerClient.onboardingPlan(new OnboardingPlanCommand(userId, offer.getId(),
                        offerPayload(offer), positionAnalysis))));
        Map<String, Object> body = new LinkedHashMap<>();
        if (result.generated() && result.payload() != null && !result.payload().isNull()) {
            String checklist = payloadField(result.payload(), "checklist", "[]");
            String goals = payloadField(result.payload(), "goals", "{}");
            OnboardingPlan existing = plans.findByApplicationId(applicationId).orElse(null);
            OnboardingPlan plan;
            if (existing != null) {
                existing.regenerate(checklist, goals);
                plan = existing;
            } else {
                plan = OnboardingPlan.create(UUID.randomUUID().toString(), applicationId, checklist, goals);
            }
            body.put("generated", true);
            body.put("plan", toView(plans.save(plan)));
            body.put("error", null);
        } else {
            body.put("generated", false);
            body.put("plan", null);
            body.put("error", result.error() == null ? AI_UNAVAILABLE : result.error());
        }
        return body;
    }

    @Transactional(readOnly = true)
    public OnboardingPlanView get(String userId, String applicationId) {
        applicationService.requireOwned(userId, applicationId);
        return plans.findByApplicationId(applicationId).map(this::toView).orElse(null);
    }

    /** 人工编辑覆盖：只改传入字段，不刷新 generatedAt（区别于 AI 再生成）。 */
    @Transactional
    public OnboardingPlanView update(String userId, String applicationId, OnboardingPlanUpdateCommand command) {
        applicationService.requireOwned(userId, applicationId);
        OnboardingPlan plan = plans.findByApplicationId(applicationId)
                .orElseThrow(() -> BusinessException.notFound("PLAN_NOT_FOUND", "入职计划不存在"));
        try {
            plan.manualEdit(command.checklist() == null ? null : objectMapper.writeValueAsString(command.checklist()),
                    command.goals() == null ? null : objectMapper.writeValueAsString(command.goals()));
        } catch (Exception e) {
            throw BusinessException.badRequest("PLAN_INVALID", "入职计划内容不是合法 JSON");
        }
        return toView(plans.save(plan));
    }

    private OnboardingPlanView toView(OnboardingPlan plan) {
        return OnboardingPlanView.of(plan, parseOrNull(plan.getChecklistJson()), parseOrNull(plan.getGoalsJson()));
    }

    private JsonNode parseOrNull(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readTree(json);
        } catch (Exception e) {
            return null;
        }
    }

    /** Feign 响应拆包：success=false 时按 AI 失败处理（网关会降级为 generated=false 并退款）。 */
    private JsonNode unwrap(ApiResponse<JsonNode> response) {
        if (response == null || !response.success()) {
            String message = response == null || response.error() == null
                    ? AI_UNAVAILABLE : response.error().message();
            throw BusinessException.badRequest("AI_FAILED", message);
        }
        return response.data();
    }

    /**
     * 喂给 AI 的 Offer 节点：与 OfferView 字段一致，时间用 ISO-8601 字符串显式写入
     * （不依赖 ObjectMapper 的 JSR310 模块注册，裸 mapper 也不会抛异常）。
     */
    private JsonNode offerPayload(Offer offer) {
        var node = objectMapper.createObjectNode();
        node.put("id", offer.getId());
        node.put("applicationId", offer.getApplicationId());
        node.put("baseSalary", offer.getBaseSalary());
        node.put("bonus", offer.getBonus());
        node.put("equity", offer.getEquity());
        node.put("benefits", offer.getBenefits());
        node.put("location", offer.getLocation());
        node.put("receivedAt", offer.getReceivedAt() == null ? null : offer.getReceivedAt().toString());
        node.put("deadlineAt", offer.getDeadlineAt() == null ? null : offer.getDeadlineAt().toString());
        node.put("status", offer.getStatus().name());
        return node;
    }

    /** AI 产出约定：data 形如 {"checklist":[...],"goals":{...}}，缺省给空结构。 */
    private static String payloadField(JsonNode payload, String field, String fallback) {
        JsonNode node = payload.get(field);
        if (node == null || node.isNull() || node.isMissingNode()) {
            return fallback;
        }
        return node.toString();
    }
}
