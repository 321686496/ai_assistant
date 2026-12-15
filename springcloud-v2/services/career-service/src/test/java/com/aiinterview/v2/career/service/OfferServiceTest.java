package com.aiinterview.v2.career.service;

import com.aiinterview.v2.career.dto.OfferDtos.OfferCommand;
import com.aiinterview.v2.career.dto.OfferDtos.OfferView;
import com.aiinterview.v2.career.entity.Application;
import com.aiinterview.v2.career.entity.ApplicationStatus;
import com.aiinterview.v2.career.entity.Offer;
import com.aiinterview.v2.career.entity.OfferStatus;
import com.aiinterview.v2.career.repository.OfferRepository;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.common.feign.client.AiCareerClient;
import com.aiinterview.v2.common.quota.QuotaKeys;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OfferServiceTest {

    private static final String USER_ID = "u-1";

    private OfferRepository offers;
    private ApplicationService applicationService;
    private OnboardingPlanService onboardingPlanService;
    private CareerAiGateway aiGateway;
    private AiCareerClient aiCareerClient;
    private OfferService offerService;
    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        offers = mock(OfferRepository.class);
        applicationService = mock(ApplicationService.class);
        onboardingPlanService = mock(OnboardingPlanService.class);
        aiGateway = mock(CareerAiGateway.class);
        aiCareerClient = mock(AiCareerClient.class);
        offerService = new OfferService(offers, applicationService, onboardingPlanService,
                aiGateway, aiCareerClient, mapper);
    }

    @Test
    void 创建offer挂到申请() {
        when(offers.save(any())).thenAnswer(inv -> inv.getArgument(0));

        OfferView view = offerService.create(USER_ID, "a-1", new OfferCommand(
                "30k", "年终 3 个月", "期权 0.1%", "五险一金", "上海", null, null));

        assertThat(view.status()).isEqualTo("RECEIVED");
        assertThat(view.applicationId()).isEqualTo("a-1");
    }

    @Test
    void 非RECEIVED状态accept返回409() {
        Offer offer = Offer.create("o-1", "a-1", "30k", null, null, null, null, null, null);
        offer.changeStatus(OfferStatus.DECLINED);
        when(offers.findByIdAndApplicationIdAndDeletedFalse("o-1", "a-1")).thenReturn(Optional.of(offer));

        assertThatThrownBy(() -> offerService.accept(USER_ID, "a-1", "o-1", null))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(409);
                    assertThat(e.getCode()).isEqualTo("ILLEGAL_TRANSITION");
                });
    }

    @Test
    void accept后申请置ACCEPTED并生成入职计划() {
        Offer offer = Offer.create("o-1", "a-1", "30k", null, null, null, null, null, null);
        Application application = Application.create("a-1", USER_ID, "c-1", "p-1", null, null, null);
        application.changeStatus(ApplicationStatus.OFFER);
        when(applicationService.requireOwned(USER_ID, "a-1")).thenReturn(application);
        when(offers.findByIdAndApplicationIdAndDeletedFalse("o-1", "a-1")).thenReturn(Optional.of(offer));
        when(onboardingPlanService.generate(USER_ID, "a-1", "o-1"))
                .thenReturn(Map.of("generated", true));

        Map<String, Object> result = offerService.accept(USER_ID, "a-1", "o-1", null);

        assertThat(offer.getStatus()).isEqualTo(OfferStatus.ACCEPTED);
        assertThat(application.getStatus()).isEqualTo(ApplicationStatus.ACCEPTED);
        assertThat(result.get("onboardingPlanGenerated")).isEqualTo(Boolean.TRUE);
        verify(offers).save(offer);
        verify(applicationService).save(application);
    }

    @Test
    void compare少于两个offer返回400() {
        assertThatThrownBy(() -> offerService.compare(USER_ID, List.of("o-1"), null, "rid-1"))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(400);
                    assertThat(e.getCode()).isEqualTo("OFFER_IDS_REQUIRED");
                });
    }

    @Test
    void compare越权offer返回404() {
        Offer mine = Offer.create("o-1", "a-1", "30k", null, null, null, null, null, null);
        when(offers.findById("o-1")).thenReturn(Optional.of(mine));
        when(applicationService.requireOwned(USER_ID, "a-1")).thenReturn(
                Application.create("a-1", USER_ID, "c-1", "p-1", null, null, null));
        when(offers.findById("o-other")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> offerService.compare(USER_ID, List.of("o-1", "o-other"), null, "rid-1"))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(404);
                    assertThat(e.getCode()).isEqualTo("OFFER_NOT_FOUND");
                });
    }

    @Test
    void compare成功调用AI并扣配额() {
        when(offers.findById("o-1")).thenReturn(Optional.of(
                Offer.create("o-1", "a-1", "30k", null, null, null, null, null, null)));
        when(offers.findById("o-2")).thenReturn(Optional.of(
                Offer.create("o-2", "a-1", "35k", null, null, null, null, null, null)));
        when(applicationService.requireOwned(eq(USER_ID), anyString())).thenReturn(
                Application.create("a-1", USER_ID, "c-1", "p-1", null, null, null));
        when(aiGateway.call(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(new CareerAiGateway.AiCallResult(true,
                        mapper.createObjectNode().put("verdict", "o-1"), null));
        when(aiCareerClient.compareOffers(any()))
                .thenReturn(ApiResponse.ok(mapper.createObjectNode()));

        Map<String, Object> result = offerService.compare(USER_ID, List.of("o-1", "o-2"), null, "rid-9");

        assertThat(result.get("generated")).isEqualTo(Boolean.TRUE);
        assertThat(result.get("analysis").toString()).contains("verdict");
        verify(aiGateway).call(eq(USER_ID), eq(QuotaKeys.OFFER_COMPARE),
                eq("offer-compare"), anyString(), eq("rid-9"), anyString(), any());
    }

    @Test
    void 计划配额不足不影响accept本身() {
        Offer offer = Offer.create("o-1", "a-1", "30k", null, null, null, null, null, null);
        Application application = Application.create("a-1", USER_ID, "c-1", "p-1", null, null, null);
        application.changeStatus(ApplicationStatus.OFFER);
        when(applicationService.requireOwned(USER_ID, "a-1")).thenReturn(application);
        when(offers.findByIdAndApplicationIdAndDeletedFalse("o-1", "a-1")).thenReturn(Optional.of(offer));
        when(onboardingPlanService.generate(USER_ID, "a-1", "o-1"))
                .thenThrow(BusinessException.paymentRequired("INSUFFICIENT_QUOTA", "可用额度不足"));

        Map<String, Object> result = offerService.accept(USER_ID, "a-1", "o-1", null);

        // offer 与申请状态流转成功（accept 本身不扣费）；计划生成失败仅体现在返回体
        assertThat(offer.getStatus()).isEqualTo(OfferStatus.ACCEPTED);
        assertThat(result.get("onboardingPlanGenerated")).isEqualTo(Boolean.FALSE);
        assertThat(result.get("onboardingPlanError")).isEqualTo("可用额度不足");
    }

    @Test
    void 申请已terminal时accept不重复流转申请() {
        Offer offer = Offer.create("o-1", "a-1", "30k", null, null, null, null, null, null);
        Application application = Application.create("a-1", USER_ID, "c-1", "p-1", null, null, null);
        application.changeStatus(ApplicationStatus.REJECTED);
        when(applicationService.requireOwned(USER_ID, "a-1")).thenReturn(application);
        when(offers.findByIdAndApplicationIdAndDeletedFalse("o-1", "a-1")).thenReturn(Optional.of(offer));
        when(onboardingPlanService.generate(USER_ID, "a-1", "o-1")).thenReturn(Map.of("generated", false));

        Map<String, Object> result = offerService.accept(USER_ID, "a-1", "o-1", null);

        // Offer 侧独立流转成功；申请保持 REJECTED（terminal 不再流转，避免 409 打断 accept）
        assertThat(offer.getStatus()).isEqualTo(OfferStatus.ACCEPTED);
        assertThat(application.getStatus()).isEqualTo(ApplicationStatus.REJECTED);
        assertThat(result.get("onboardingPlanGenerated")).isEqualTo(Boolean.FALSE);
        verify(applicationService, org.mockito.Mockito.never()).save(application);
    }

    @Test
    void 非法状态名更新返回400() {
        Offer offer = Offer.create("o-1", "a-1", "30k", null, null, null, null, null, null);
        when(offers.findByIdAndApplicationIdAndDeletedFalse("o-1", "a-1")).thenReturn(Optional.of(offer));

        assertThatThrownBy(() -> offerService.update(USER_ID, "a-1", "o-1",
                new com.aiinterview.v2.career.dto.OfferDtos.OfferUpdateCommand(
                        null, null, null, null, null, null, "NOPE")))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(400);
                    assertThat(e.getCode()).isEqualTo("INVALID_STATUS");
                });
    }
}
