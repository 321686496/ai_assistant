package com.aiinterview.v2.career.service;

import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.common.feign.client.AiCareerClient;
import com.aiinterview.v2.common.feign.client.UserAiQuotaClient;
import com.aiinterview.v2.common.feign.client.UserAiQuotaClient.AiDebitCommand;
import com.aiinterview.v2.common.feign.client.UserAiQuotaClient.AiQuotaPayload;
import com.aiinterview.v2.common.quota.QuotaKeys;
import com.fasterxml.jackson.databind.ObjectMapper;
import feign.FeignException;
import feign.Request;
import feign.Response;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * CareerAiGateway 纯单测：验证配额幂等扣减、402 冒泡、AI 失败退款降级与 requestId 缺省。
 */
class CareerAiGatewayTest {

    private static final String USER_ID = "u-1";

    private AiCareerClient aiCareerClient;
    private UserAiQuotaClient userAiQuotaClient;
    private CareerAiGateway gateway;
    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        aiCareerClient = mock(AiCareerClient.class);
        userAiQuotaClient = mock(UserAiQuotaClient.class);
        gateway = new CareerAiGateway(aiCareerClient, userAiQuotaClient, mapper);
    }

    @Test
    void 配额扣减成功且AI成功时返回generated() throws Exception {
        when(userAiQuotaClient.aiDebit(eq(USER_ID), any(AiDebitCommand.class)))
                .thenReturn(ApiResponse.ok(new AiQuotaPayload(9, QuotaKeys.OFFER_COMPARE)));
        when(aiCareerClient.compareOffers(any()))
                .thenReturn(ApiResponse.ok(mapper.createObjectNode().put("verdict", "offerA")));

        CareerAiGateway.AiCallResult result = gateway.call(USER_ID, QuotaKeys.OFFER_COMPARE,
                "offer-compare", "req-1", "rid-1", "对比", () -> aiCareerClient.compareOffers(null).data());

        assertThat(result.generated()).isTrue();
        assertThat(result.payload().at("/verdict").asText()).isEqualTo("offerA");
        ArgumentCaptor<AiDebitCommand> captor = ArgumentCaptor.forClass(AiDebitCommand.class);
        verify(userAiQuotaClient).aiDebit(eq(USER_ID), captor.capture());
        assertThat(captor.getValue().operationId()).isEqualTo("career:offer-compare:req-1:rid-1");
        assertThat(captor.getValue().quotaKey()).isEqualTo(QuotaKeys.OFFER_COMPARE);
    }

    @Test
    void 额度不足时402冒泡且不调用AI() {
        when(userAiQuotaClient.aiDebit(eq(USER_ID), any(AiDebitCommand.class)))
                .thenThrow(BusinessException.paymentRequired("INSUFFICIENT_QUOTA", "可用额度不足"));

        assertThatThrownBy(() -> gateway.call(USER_ID, QuotaKeys.OFFER_COMPARE,
                "offer-compare", "req-1", "rid-1", "对比", () -> null))
                .isInstanceOfSatisfying(BusinessException.class, e ->
                        assertThat(e.getStatus()).isEqualTo(402));
    }

    @Test
    void ai失败时退款并返回generatedFalse() {
        when(userAiQuotaClient.aiDebit(eq(USER_ID), any(AiDebitCommand.class)))
                .thenReturn(ApiResponse.ok(new AiQuotaPayload(9, QuotaKeys.ONBOARDING_PLAN)));
        when(aiCareerClient.onboardingPlan(any()))
                .thenThrow(feignError(500, "{\"error\":{\"code\":\"AI_DOWN\"}}"));

        CareerAiGateway.AiCallResult result = gateway.call(USER_ID, QuotaKeys.ONBOARDING_PLAN,
                "onboarding-plan", "app-1", "rid-2", "生成计划",
                () -> aiCareerClient.onboardingPlan(null).data());

        assertThat(result.generated()).isFalse();
        assertThat(result.payload()).isNull();
        assertThat(result.error()).isNotBlank();
        ArgumentCaptor<AiDebitCommand> captor = ArgumentCaptor.forClass(AiDebitCommand.class);
        verify(userAiQuotaClient).refundQuietly(eq(USER_ID), captor.capture());
        assertThat(captor.getValue().operationId()).isEqualTo("career:onboarding-plan:app-1:rid-2:refund");
    }

    @Test
    void quotaKey为空时跳过扣减直接调用() {
        when(aiCareerClient.analyzeJd(any()))
                .thenReturn(ApiResponse.ok(mapper.createObjectNode().put("ok", true)));

        CareerAiGateway.AiCallResult result = gateway.call(USER_ID, null,
                "jd-analysis", "p-1", "rid-3", "JD 分析", () -> aiCareerClient.analyzeJd(null).data());

        assertThat(result.generated()).isTrue();
        verify(userAiQuotaClient, org.mockito.Mockito.never()).aiDebit(any(), any());
    }

    @Test
    void requestId为空时自动生成保证operationId确定() {
        when(aiCareerClient.analyzeJd(any()))
                .thenReturn(ApiResponse.ok(mapper.createObjectNode()));

        gateway.call(USER_ID, null, "jd-analysis", "p-1", "", "JD 分析",
                () -> aiCareerClient.analyzeJd(null).data());

        assertThat(CareerAiGateway.lastOperationId()).matches("career:jd-analysis:p-1:.+");
    }

    private FeignException feignError(int status, String body) {
        Request request = Request.create(Request.HttpMethod.POST, "/internal/ai/career",
                Map.of(), null, StandardCharsets.UTF_8);
        return FeignException.errorStatus("aiCall", Response.builder()
                .status(status)
                .reason("error")
                .request(request)
                .body(body, StandardCharsets.UTF_8)
                .build());
    }
}
