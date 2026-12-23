package com.aiinterview.v2.career.service;

import com.aiinterview.v2.career.dto.OnboardingPlanDtos.OnboardingPlanUpdateCommand;
import com.aiinterview.v2.career.dto.OnboardingPlanDtos.OnboardingPlanView;
import com.aiinterview.v2.career.entity.Application;
import com.aiinterview.v2.career.entity.Offer;
import com.aiinterview.v2.career.entity.OnboardingPlan;
import com.aiinterview.v2.career.repository.OfferRepository;
import com.aiinterview.v2.career.repository.OnboardingPlanRepository;
import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.common.feign.client.AiCareerClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 入职计划纯单测：accept 联动生成（幂等、扣配额、AI 失败降级）、查询与人工编辑覆盖。
 */
class OnboardingPlanServiceTest {

    private static final String USER_ID = "u-1";

    private OnboardingPlanRepository plans;
    private OfferRepository offers;
    private ApplicationService applicationService;
    private PositionService positionService;
    private CareerAiGateway aiGateway;
    private AiCareerClient aiCareerClient;
    private OnboardingPlanService planService;
    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        plans = mock(OnboardingPlanRepository.class);
        offers = mock(OfferRepository.class);
        applicationService = mock(ApplicationService.class);
        positionService = mock(PositionService.class);
        aiGateway = mock(CareerAiGateway.class);
        aiCareerClient = mock(AiCareerClient.class);
        planService = new OnboardingPlanService(plans, offers, applicationService,
                positionService, aiGateway, aiCareerClient, mapper);
    }

    @Test
    void 已存在计划时幂等返回不扣配额() {
        OnboardingPlan existing = OnboardingPlan.create("op-1", "a-1", "[\"办入职\"]", "{\"day30\":[]}");
        when(plans.findByApplicationId("a-1")).thenReturn(Optional.of(existing));

        Map<String, Object> result = planService.generate(USER_ID, "a-1", "o-1");

        assertThat(result.get("generated")).isEqualTo(Boolean.TRUE);
        verify(aiGateway, never())
                .call(any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void generate成功落库() {
        when(plans.findByApplicationId("a-1")).thenReturn(Optional.empty());
        when(offers.findById("o-1")).thenReturn(Optional.of(
                Offer.create("o-1", "a-1", "30k", null, null, null, null, null, null)));
        when(applicationService.requireOwned(USER_ID, "a-1")).thenReturn(
                Application.create("a-1", USER_ID, "c-1", "p-1", null, null, null));
        var payload = mapper.createObjectNode();
        payload.putArray("checklist").add("办工牌");
        payload.putObject("goals").putArray("day30").add("熟悉团队");
        when(aiGateway.call(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(new CareerAiGateway.AiCallResult(true, payload, null));
        when(plans.save(any())).thenAnswer(inv -> inv.getArgument(0));

        Map<String, Object> result = planService.generate(USER_ID, "a-1", "o-1");

        assertThat(result.get("generated")).isEqualTo(Boolean.TRUE);
        OnboardingPlanView view = (OnboardingPlanView) result.get("plan");
        assertThat(view.applicationId()).isEqualTo("a-1");
        assertThat(view.checklist().at("/0").asText()).isEqualTo("办工牌");
        assertThat(view.goals().at("/day30/0").asText()).isEqualTo("熟悉团队");
        assertThat(view.generatedAt()).isNotNull();
        verify(plans).save(any(OnboardingPlan.class));
    }

    @Test
    void AI失败返回generatedFalse() {
        when(plans.findByApplicationId("a-1")).thenReturn(Optional.empty());
        when(offers.findById("o-1")).thenReturn(Optional.of(
                Offer.create("o-1", "a-1", "30k", null, null, null, null, null, null)));
        when(applicationService.requireOwned(USER_ID, "a-1")).thenReturn(
                Application.create("a-1", USER_ID, "c-1", "p-1", null, null, null));
        when(aiGateway.call(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(new CareerAiGateway.AiCallResult(false, null, "AI 服务暂不可用，可稍后重试"));

        Map<String, Object> result = planService.generate(USER_ID, "a-1", "o-1");

        assertThat(result.get("generated")).isEqualTo(Boolean.FALSE);
        assertThat(result.get("error")).isEqualTo("AI 服务暂不可用，可稍后重试");
        verify(plans, never()).save(any(OnboardingPlan.class));
    }

    @Test
    void get无计划时返回null() {
        when(plans.findByApplicationId("a-1")).thenReturn(Optional.empty());

        assertThat(planService.get(USER_ID, "a-1")).isNull();
    }

    @Test
    void patch人工编辑覆盖() {
        OnboardingPlan existing = OnboardingPlan.create("op-1", "a-1", "[]", "{}");
        when(plans.findByApplicationId("a-1")).thenReturn(Optional.of(existing));
        when(plans.save(any())).thenAnswer(inv -> inv.getArgument(0));

        OnboardingPlanView view = planService.update(USER_ID, "a-1",
                new OnboardingPlanUpdateCommand(mapper.createArrayNode().add("完成入职培训"), mapper.createObjectNode()));

        assertThat(view.checklist().at("/0").asText()).isEqualTo("完成入职培训");
        assertThat(view.generatedAt()).isEqualTo(existing.getGeneratedAt());
    }

    @Test
    void generateForApplication成功落库并可被get读到() {
        when(applicationService.requireOwned(USER_ID, "a-2")).thenReturn(
                Application.create("a-2", USER_ID, "c-1", "p-1", "r-1", null, null));
        when(offers.findByApplicationIdAndDeletedFalseOrderByReceivedAtDesc("a-2")).thenReturn(java.util.List.of(
                Offer.create("o-2", "a-2", "30k", null, null, null, null, null, null)));
        when(plans.findByApplicationId("a-2")).thenReturn(Optional.empty());
        var payload = mapper.createObjectNode();
        payload.putArray("checklist").add("签合同");
        payload.putObject("goals").putArray("day60").add("独立负责模块");
        when(aiGateway.call(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(new CareerAiGateway.AiCallResult(true, payload, null));
        when(plans.save(any())).thenAnswer(inv -> inv.getArgument(0));

        Map<String, Object> result = planService.generateForApplication(USER_ID, "a-2", "rid-g1");

        assertThat(result.get("generated")).isEqualTo(Boolean.TRUE);
        assertThat(result).containsKey("error");
        org.assertj.core.api.Assertions.assertThat((Object) result.get("error")).isNull();
        OnboardingPlanView view = (OnboardingPlanView) result.get("plan");
        assertThat(view.applicationId()).isEqualTo("a-2");
        assertThat(view.checklist().at("/0").asText()).isEqualTo("签合同");
        assertThat(view.goals().at("/day60/0").asText()).isEqualTo("独立负责模块");
        assertThat(view.generatedAt()).isNotNull();
        verify(plans).save(any(OnboardingPlan.class));
    }

    @Test
    void generateForApplication已有计划时再生成覆盖并刷新generatedAt() throws Exception {
        when(applicationService.requireOwned(USER_ID, "a-2")).thenReturn(
                Application.create("a-2", USER_ID, "c-1", "p-1", null, null, null));
        when(offers.findByApplicationIdAndDeletedFalseOrderByReceivedAtDesc("a-2")).thenReturn(java.util.List.of(
                Offer.create("o-2", "a-2", "30k", null, null, null, null, null, null)));
        OnboardingPlan existing = OnboardingPlan.create("op-old", "a-2", "[\"旧\"]", "{}");
        java.time.Instant oldGeneratedAt = existing.getGeneratedAt();
        Thread.sleep(2);
        when(plans.findByApplicationId("a-2")).thenReturn(Optional.of(existing));
        var payload = mapper.createObjectNode();
        payload.putArray("checklist").add("新清单");
        payload.putObject("goals");
        when(aiGateway.call(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(new CareerAiGateway.AiCallResult(true, payload, null));
        when(plans.save(any())).thenAnswer(inv -> inv.getArgument(0));

        Map<String, Object> result = planService.generateForApplication(USER_ID, "a-2", null);

        assertThat(result.get("generated")).isEqualTo(Boolean.TRUE);
        OnboardingPlanView view = (OnboardingPlanView) result.get("plan");
        assertThat(view.id()).isEqualTo("op-old");
        assertThat(view.checklist().at("/0").asText()).isEqualTo("新清单");
        assertThat(view.generatedAt()).isAfter(oldGeneratedAt);
        verify(plans).save(existing);
    }

    @Test
    void generateForApplicationAI降级返回generatedFalse且不落库() {
        when(applicationService.requireOwned(USER_ID, "a-2")).thenReturn(
                Application.create("a-2", USER_ID, "c-1", "p-1", null, null, null));
        when(offers.findByApplicationIdAndDeletedFalseOrderByReceivedAtDesc("a-2")).thenReturn(java.util.List.of(
                Offer.create("o-2", "a-2", "30k", null, null, null, null, null, null)));
        when(aiGateway.call(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(new CareerAiGateway.AiCallResult(false, null, "AI 服务暂不可用，可稍后重试"));

        Map<String, Object> result = planService.generateForApplication(USER_ID, "a-2", "rid-g2");

        assertThat(result.get("generated")).isEqualTo(Boolean.FALSE);
        assertThat(result).containsKey("plan");
        org.assertj.core.api.Assertions.assertThat((Object) result.get("plan")).isNull();
        assertThat(result.get("error")).isEqualTo("AI 服务暂不可用，可稍后重试");
        verify(plans, never()).save(any(OnboardingPlan.class));
        verify(aiGateway).call(org.mockito.ArgumentMatchers.eq(USER_ID),
                org.mockito.ArgumentMatchers.eq(com.aiinterview.v2.common.quota.QuotaKeys.ONBOARDING_PLAN),
                org.mockito.ArgumentMatchers.eq("onboarding-plan"),
                org.mockito.ArgumentMatchers.eq("a-2"),
                org.mockito.ArgumentMatchers.eq("rid-g2"),
                org.mockito.ArgumentMatchers.anyString(), any());
    }

    @Test
    void generateForApplication申请不存在时404且不扣配额() {
        when(applicationService.requireOwned(USER_ID, "a-404"))
                .thenThrow(BusinessException.notFound("APPLICATION_NOT_FOUND", "申请不存在"));

        assertThatThrownBy(() -> planService.generateForApplication(USER_ID, "a-404", null))
                .isInstanceOfSatisfying(BusinessException.class, e ->
                        assertThat(e.getCode()).isEqualTo("APPLICATION_NOT_FOUND"));
        verify(aiGateway, never()).call(any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void 申请不存在时404() {
        when(plans.findByApplicationId("a-404")).thenReturn(Optional.empty());
        when(applicationService.requireOwned(USER_ID, "a-404"))
                .thenThrow(BusinessException.notFound("APPLICATION_NOT_FOUND", "申请不存在"));

        assertThatThrownBy(() -> planService.get(USER_ID, "a-404"))
                .isInstanceOfSatisfying(BusinessException.class, e ->
                        assertThat(e.getCode()).isEqualTo("APPLICATION_NOT_FOUND"));
    }
}
