package com.aiinterview.v2.career.service;

import com.aiinterview.v2.career.dto.OfferDtos.OfferCommand;
import com.aiinterview.v2.career.dto.OfferDtos.OfferUpdateCommand;
import com.aiinterview.v2.career.dto.OfferDtos.OfferView;
import com.aiinterview.v2.career.entity.Application;
import com.aiinterview.v2.career.entity.ApplicationStatus;
import com.aiinterview.v2.career.entity.Offer;
import com.aiinterview.v2.career.entity.OfferStatus;
import com.aiinterview.v2.career.repository.OfferRepository;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.common.feign.client.AiCareerClient;
import com.aiinterview.v2.common.feign.client.AiCareerClient.OfferCompareCommand;
import com.aiinterview.v2.common.quota.QuotaKeys;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Offer 录入/流转/对比/接受；accept 联动申请置 ACCEPTED 并触发生成入职计划。
 * 越权与不存在统一 404 OFFER_NOT_FOUND（先校验申请归属，再以 applicationId + offerId 双键定位）；
 * 非法流转 409 ILLEGAL_TRANSITION；对比 AI 失败返回 generated=false 不抛 5xx，配额退款由网关处理。
 */
@Service
public class OfferService {

    /** AI 侧未给出说明时的兜底话术。 */
    private static final String AI_UNAVAILABLE = "AI 服务暂不可用，可稍后重试";

    private final OfferRepository offers;
    private final ApplicationService applicationService;
    private final OnboardingPlanService onboardingPlanService;
    private final CareerAiGateway aiGateway;
    private final AiCareerClient aiCareerClient;
    private final ObjectMapper objectMapper;

    public OfferService(OfferRepository offers, ApplicationService applicationService,
                        OnboardingPlanService onboardingPlanService, CareerAiGateway aiGateway,
                        AiCareerClient aiCareerClient, ObjectMapper objectMapper) {
        this.offers = offers;
        this.applicationService = applicationService;
        this.onboardingPlanService = onboardingPlanService;
        this.aiGateway = aiGateway;
        this.aiCareerClient = aiCareerClient;
        this.objectMapper = objectMapper;
    }

    /** Offer 列表：按收到时间倒序（最新在前）。 */
    @Transactional(readOnly = true)
    public List<OfferView> list(String userId, String applicationId) {
        applicationService.requireOwned(userId, applicationId);
        return offers.findByApplicationIdAndDeletedFalseOrderByReceivedAtDesc(applicationId).stream()
                .map(OfferView::of).toList();
    }

    @Transactional(readOnly = true)
    public OfferView get(String userId, String applicationId, String offerId) {
        applicationService.requireOwned(userId, applicationId);
        return OfferView.of(requireOwned(applicationId, offerId));
    }

    @Transactional
    public OfferView create(String userId, String applicationId, OfferCommand command) {
        applicationService.requireOwned(userId, applicationId);
        Offer offer = Offer.create(UUID.randomUUID().toString(), applicationId, command.baseSalary(),
                command.bonus(), command.equity(), command.benefits(), command.location(),
                command.receivedAt(), command.deadlineAt());
        return OfferView.of(offers.save(offer));
    }

    /**
     * 局部更新：status 走 OfferStatus 状态机（相同状态 no-op，非法流转 409）；
     * 其余字段 null 表示不修改。ACCEPTED 请走 accept（需联动申请与入职计划）。
     */
    @Transactional
    public OfferView update(String userId, String applicationId, String offerId, OfferUpdateCommand command) {
        applicationService.requireOwned(userId, applicationId);
        Offer offer = requireOwned(applicationId, offerId);
        if (command.status() != null && !command.status().isBlank()) {
            OfferStatus target;
            try {
                target = OfferStatus.valueOf(command.status().trim().toUpperCase());
            } catch (IllegalArgumentException e) {
                throw BusinessException.badRequest("INVALID_STATUS", "非法的 Offer 状态：" + command.status());
            }
            if (target != offer.getStatus()) {
                if (!offer.getStatus().canTransitionTo(target)) {
                    throw BusinessException.conflict("ILLEGAL_TRANSITION",
                            "Offer 当前状态为 " + offer.getStatus() + "，不允许流转到 " + target);
                }
                offer.changeStatus(target);
            }
        }
        offer.update(command.baseSalary(), command.bonus(), command.equity(), command.benefits(),
                command.location(), command.deadlineAt());
        return OfferView.of(offers.save(offer));
    }

    /**
     * 多 Offer 对比（AI，扣 offerCompare 配额）；对比结果不落库，直接返回给前端展示。
     * 任一 Offer 不属于该用户（或其所属申请不属于该用户）一律 404 OFFER_NOT_FOUND。
     */
    @Transactional(readOnly = true)
    public Map<String, Object> compare(String userId, List<String> offerIds,
                                       JsonNode preference, String requestId) {
        if (offerIds == null || offerIds.size() < 2) {
            throw BusinessException.badRequest("OFFER_IDS_REQUIRED", "请至少选择两个 Offer 进行对比");
        }
        List<JsonNode> payloads = new ArrayList<>();
        for (String offerId : offerIds) {
            Offer offer = offers.findById(offerId)
                    .orElseThrow(() -> BusinessException.notFound("OFFER_NOT_FOUND", "Offer 不存在"));
            applicationService.requireOwned(userId, offer.getApplicationId());
            payloads.add(offerPayload(offer));
        }
        CareerAiGateway.AiCallResult result = aiGateway.call(userId, QuotaKeys.OFFER_COMPARE,
                "offer-compare", String.join(",", offerIds), requestId, "多 Offer 对比",
                () -> unwrap(aiCareerClient.compareOffers(
                        new OfferCompareCommand(userId, payloads, preference))));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("generated", result.generated());
        body.put("analysis", result.payload());
        body.put("error", result.error() == null ? (result.generated() ? null : AI_UNAVAILABLE) : result.error());
        return body;
    }

    /**
     * 接受 Offer：Offer 状态流转 → 申请置 ACCEPTED（非 terminal 时）→ 生成入职计划。
     * accept 本身不扣配额；计划生成的配额扣减/失败处理在 OnboardingPlanService.generate，
     * 其异常（含 402 配额不足）降级为返回体 onboardingPlanGenerated=false，不回滚 accept。
     */
    @Transactional
    public Map<String, Object> accept(String userId, String applicationId, String offerId, String requestId) {
        Application application = applicationService.requireOwned(userId, applicationId);
        Offer offer = requireOwned(applicationId, offerId);
        if (!offer.getStatus().canTransitionTo(OfferStatus.ACCEPTED)) {
            throw BusinessException.conflict("ILLEGAL_TRANSITION",
                    "Offer 当前状态为 " + offer.getStatus() + "，不允许接受");
        }
        offer.changeStatus(OfferStatus.ACCEPTED);
        offers.save(offer);
        // 申请已是 terminal（REJECTED/CLOSED）时不再流转（canTransitionTo 对 terminal 恒 false），
        // 非 terminal 按主链跳级规则直接置 ACCEPTED
        if (!application.getStatus().isTerminal()) {
            application.changeStatus(ApplicationStatus.ACCEPTED);
            applicationService.save(application);
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("offer", OfferView.of(offer));
        try {
            Map<String, Object> planResult = onboardingPlanService.generate(userId, applicationId, offerId);
            body.put("onboardingPlanGenerated", Boolean.TRUE.equals(planResult.get("generated")));
            body.put("onboardingPlan", planResult.get("plan"));
            body.put("onboardingPlanError", planResult.get("error"));
        } catch (BusinessException e) {
            body.put("onboardingPlanGenerated", false);
            body.put("onboardingPlan", null);
            body.put("onboardingPlanError", e.getMessage());
        }
        return body;
    }

    /** Task 13/14 复用：以 applicationId + offerId 双键定位未删除 Offer（不存在/已删 404）。 */
    @Transactional(readOnly = true)
    public Offer requireOwned(String applicationId, String offerId) {
        return offers.findByIdAndApplicationIdAndDeletedFalse(offerId, applicationId)
                .orElseThrow(() -> BusinessException.notFound("OFFER_NOT_FOUND", "Offer 不存在"));
    }

    /** Feign 响应拆包：success=false 时按 AI 失败处理（网关会降级为 generated=false）。 */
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
     * （不依赖 ObjectMapper 的 JSR310 模块注册，裸 mapper 也能序列化）。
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
}
