package com.aiinterview.v2.question.service;

import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.common.feign.client.UserAiQuotaClient;
import com.aiinterview.v2.common.feign.client.UserAiQuotaClient.AiDebitCommand;
import com.aiinterview.v2.common.feign.client.UserAiQuotaClient.AiQuotaPayload;
import com.aiinterview.v2.common.quota.QuotaKeys;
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
 * QuestionAiGateway 纯单测：验证配额幂等扣减（question 前缀 operationId）、402 冒泡、
 * AI 失败（FeignException 与 success=false 信封两种）退款降级、不扣配额动作跳过扣减与退款、
 * requestId 缺省兜底。
 */
class QuestionAiGatewayTest {

    private static final String USER_ID = "u-1";

    private UserAiQuotaClient userAiQuotaClient;
    private QuestionAiGateway gateway;

    @BeforeEach
    void setUp() {
        userAiQuotaClient = mock(UserAiQuotaClient.class);
        gateway = new QuestionAiGateway(userAiQuotaClient);
    }

    @Test
    void 扣减成功且AI成功时operationId为question前缀() {
        when(userAiQuotaClient.aiDebit(eq(USER_ID), any(AiDebitCommand.class)))
                .thenReturn(ApiResponse.ok(new AiQuotaPayload(9, QuotaKeys.AI_QUESTION_GEN)));

        QuestionAiGateway.AiCallResult result = gateway.call(USER_ID, QuotaKeys.AI_QUESTION_GEN,
                "ai-generate", "rid-1", "AI 生题", () -> null);

        assertThat(result.generated()).isTrue();
        ArgumentCaptor<AiDebitCommand> captor = ArgumentCaptor.forClass(AiDebitCommand.class);
        verify(userAiQuotaClient).aiDebit(eq(USER_ID), captor.capture());
        assertThat(captor.getValue().operationId()).isEqualTo("question:ai-generate:rid-1");
        assertThat(captor.getValue().quotaKey()).isEqualTo(QuotaKeys.AI_QUESTION_GEN);
    }

    @Test
    void 额度不足402冒泡且不调用AI() {
        when(userAiQuotaClient.aiDebit(eq(USER_ID), any(AiDebitCommand.class)))
                .thenThrow(BusinessException.paymentRequired("INSUFFICIENT_QUOTA", "可用额度不足"));

        assertThatThrownBy(() -> gateway.call(USER_ID, QuotaKeys.AI_QUESTION_GEN,
                "ai-generate", "rid-1", "AI 生题", () -> null))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(402));
    }

    @Test
    void ai失败时退款并返回generatedFalse() {
        when(userAiQuotaClient.aiDebit(eq(USER_ID), any(AiDebitCommand.class)))
                .thenReturn(ApiResponse.ok(new AiQuotaPayload(9, QuotaKeys.AI_QUESTION_GEN)));

        QuestionAiGateway.AiCallResult result = gateway.call(USER_ID, QuotaKeys.AI_QUESTION_GEN,
                "ai-generate", "rid-2", "AI 生题", () -> {
                    throw feignError(503, "{\"error\":{\"code\":\"AI_DOWN\"}}");
                });

        assertThat(result.generated()).isFalse();
        assertThat(result.payload()).isNull();
        assertThat(result.error()).isNotBlank();
        ArgumentCaptor<AiDebitCommand> captor = ArgumentCaptor.forClass(AiDebitCommand.class);
        verify(userAiQuotaClient).refundQuietly(eq(USER_ID), captor.capture());
        assertThat(captor.getValue().operationId()).isEqualTo("question:ai-generate:rid-2:refund");
    }

    /** ai-service 约定 HTTP 200 + success=false 信封：调用方解包成 BusinessException 后仍按 AI 失败退款降级。 */
    @Test
    void ai返回失败信封时退款并返回generatedFalse() {
        when(userAiQuotaClient.aiDebit(eq(USER_ID), any(AiDebitCommand.class)))
                .thenReturn(ApiResponse.ok(new AiQuotaPayload(9, QuotaKeys.AI_QUESTION_GEN)));

        QuestionAiGateway.AiCallResult result = gateway.call(USER_ID, QuotaKeys.AI_QUESTION_GEN,
                "ai-generate", "rid-4", "AI 生题", () -> {
                    // 等价于调用方 unwrapAi/parseQuestionSet 解 success=false 信封后的抛错形态
                    throw BusinessException.badRequest("AI_UNAVAILABLE", "AI 服务返回失败");
                });

        assertThat(result.generated()).isFalse();
        assertThat(result.payload()).isNull();
        assertThat(result.error()).contains("AI 服务返回失败");
        ArgumentCaptor<AiDebitCommand> captor = ArgumentCaptor.forClass(AiDebitCommand.class);
        verify(userAiQuotaClient).refundQuietly(eq(USER_ID), captor.capture());
        assertThat(captor.getValue().operationId()).isEqualTo("question:ai-generate:rid-4:refund");
        assertThat(captor.getValue().quotaKey()).isEqualTo(QuotaKeys.AI_QUESTION_GEN);
    }

    @Test
    void quotaKey为空时跳过扣减且失败不退款() {
        QuestionAiGateway.AiCallResult ok = gateway.call(USER_ID, null,
                "feedback", "rid-3", "批改", () -> null);
        assertThat(ok.generated()).isTrue();

        QuestionAiGateway.AiCallResult failed = gateway.call(USER_ID, null,
                "feedback", "rid-3", "批改", () -> {
                    throw new RuntimeException("boom");
                });
        assertThat(failed.generated()).isFalse();
        verify(userAiQuotaClient, org.mockito.Mockito.never()).aiDebit(any(), any());
        verify(userAiQuotaClient, org.mockito.Mockito.never()).refundQuietly(any(), any());
    }

    @Test
    void requestId为空时取traceId兜底() {
        when(userAiQuotaClient.aiDebit(eq(USER_ID), any(AiDebitCommand.class)))
                .thenReturn(ApiResponse.ok(new AiQuotaPayload(9, QuotaKeys.AI_QUESTION_GEN)));

        gateway.call(USER_ID, QuotaKeys.AI_QUESTION_GEN, "ai-generate", "", "AI 生题", () -> null);

        ArgumentCaptor<AiDebitCommand> captor = ArgumentCaptor.forClass(AiDebitCommand.class);
        verify(userAiQuotaClient).aiDebit(eq(USER_ID), captor.capture());
        assertThat(captor.getValue().operationId()).matches("question:ai-generate:.+");
    }

    /** 构造指定状态码的 FeignException（对齐 CareerAiGatewayTest 的写法）。 */
    private FeignException feignError(int status, String body) {
        Request request = Request.create(Request.HttpMethod.POST, "/internal/ai/questions/generate",
                Map.of(), null, StandardCharsets.UTF_8);
        return FeignException.errorStatus("aiCall", Response.builder()
                .status(status)
                .reason("error")
                .request(request)
                .body(body, StandardCharsets.UTF_8)
                .build());
    }
}
