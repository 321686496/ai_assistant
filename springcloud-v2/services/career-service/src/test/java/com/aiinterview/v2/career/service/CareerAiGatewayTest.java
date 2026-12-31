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
    void ai返回422降级信封时透传可读原因() {
        when(userAiQuotaClient.aiDebit(eq(USER_ID), any(AiDebitCommand.class)))
                .thenReturn(ApiResponse.ok(new AiQuotaPayload(8, QuotaKeys.RESUME_PARSE)));
        String reason = "未配置模型密钥：请在「AI 配置管理」启用配置组并填写 API Key 后重试";
        when(aiCareerClient.parseResume(any()))
                .thenThrow(feignError(422, "{\"success\":false,\"data\":null,\"error\":{\"code\":\"AI_NOT_CONFIGURED\",\"message\":\""
                        + reason + "\"}}"));

        CareerAiGateway.AiCallResult result = gateway.call(USER_ID, null,
                "resume-parse", "r-1", "rid-4", "简历 AI 档案",
                () -> aiCareerClient.parseResume(null).data());

        assertThat(result.generated()).isFalse();
        assertThat(result.error()).isEqualTo(reason);
        verify(userAiQuotaClient, org.mockito.Mockito.never()).refundQuietly(any(), any());
    }

    @Test
    void ai返回解析失败时给出可读提示() {
        when(aiCareerClient.parseResume(any()))
                .thenThrow(feignError(422,
                        "{\"success\":false,\"data\":null,\"error\":{\"code\":\"AI_PARSE_FAILED\",\"message\":\"AI 返回内容中未找到 JSON 对象\"}}"));

        CareerAiGateway.AiCallResult result = gateway.call(USER_ID, null,
                "resume-parse", "r-2", "rid-5", "简历 AI 档案",
                () -> aiCareerClient.parseResume(null).data());

        assertThat(result.generated()).isFalse();
        assertThat(result.error()).isEqualTo("AI 返回内容不完整或格式异常，请稍后重试");
    }

    @Test
    void ai返回模型不可用时透传原因并压缩长度() {
        String longMessage = "模型调用失败：Request failed with status code 401 " + "x".repeat(160);
        when(aiCareerClient.parseResume(any()))
                .thenThrow(feignError(422,
                        "{\"success\":false,\"data\":null,\"error\":{\"code\":\"AI_UNAVAILABLE\",\"message\":\""
                                + longMessage + "\"}}"));

        CareerAiGateway.AiCallResult result = gateway.call(USER_ID, null,
                "resume-parse", "r-3", "rid-6", "简历 AI 档案",
                () -> aiCareerClient.parseResume(null).data());

        assertThat(result.error())
                .startsWith("模型调用失败：Request failed with status code 401")
                .endsWith("…")
                .hasSize(121);
    }

    @Test
    void ai返回401时提示检查内部令牌() {
        when(aiCareerClient.parseResume(any()))
                .thenThrow(feignError(401,
                        "{\"success\":false,\"data\":null,\"error\":{\"code\":\"UNAUTHORIZED\",\"message\":\"内部调用凭证无效\"}}"));

        CareerAiGateway.AiCallResult result = gateway.call(USER_ID, null,
                "resume-parse", "r-4", "rid-7", "简历 AI 档案",
                () -> aiCareerClient.parseResume(null).data());

        assertThat(result.error()).isEqualTo("AI 服务调用鉴权失败，请联系管理员检查内部令牌配置");
    }

    @Test
    void ai调用超时时返回超时提示() {
        Request request = Request.create(Request.HttpMethod.POST, "/internal/ai/career",
                Map.of(), null, StandardCharsets.UTF_8);
        when(aiCareerClient.parseResume(any()))
                .thenThrow(new feign.RetryableException(-1, "Read timed out",
                        Request.HttpMethod.POST, new java.net.SocketTimeoutException("Read timed out"),
                        (Long) null, request));

        CareerAiGateway.AiCallResult result = gateway.call(USER_ID, null,
                "resume-parse", "r-5", "rid-8", "简历 AI 档案",
                () -> aiCareerClient.parseResume(null).data());

        assertThat(result.error()).isEqualTo("AI 生成耗时较长，请稍后重试");
    }

    @Test
    void 连接被拒等非超时网络异常不误判为超时() {
        Request request = Request.create(Request.HttpMethod.POST, "/internal/ai/career",
                Map.of(), null, StandardCharsets.UTF_8);
        when(aiCareerClient.parseResume(any()))
                .thenThrow(new feign.RetryableException(-1, "Connection refused executing POST",
                        Request.HttpMethod.POST, (Long) null, request));

        CareerAiGateway.AiCallResult result = gateway.call(USER_ID, null,
                "resume-parse", "r-7", "rid-10", "简历 AI 档案",
                () -> aiCareerClient.parseResume(null).data());

        assertThat(result.error()).isEqualTo("AI 服务暂不可用，可稍后重试");
    }

    @Test
    void ai返回未知422错误码时回退统一话术() {
        when(aiCareerClient.parseResume(any()))
                .thenThrow(feignError(422,
                        "{\"success\":false,\"data\":null,\"error\":{\"code\":\"SOMETHING_ELSE\",\"message\":\"内部细节\"}}"));

        CareerAiGateway.AiCallResult result = gateway.call(USER_ID, null,
                "resume-parse", "r-6", "rid-9", "简历 AI 档案",
                () -> aiCareerClient.parseResume(null).data());

        assertThat(result.error()).isEqualTo("AI 服务暂不可用，可稍后重试");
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
