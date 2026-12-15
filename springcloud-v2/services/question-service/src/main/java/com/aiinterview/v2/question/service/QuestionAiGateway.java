package com.aiinterview.v2.question.service;

import com.aiinterview.v2.common.api.ApiError;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.common.feign.client.UserAiQuotaClient;
import com.aiinterview.v2.common.feign.client.UserAiQuotaClient.AiDebitCommand;
import com.fasterxml.jackson.databind.JsonNode;
import feign.FeignException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;

import java.util.UUID;
import java.util.function.Supplier;

/**
 * question-service 的 AI 触发统一网关：配额幂等扣减 → 调用 ai-service → 失败退款并降级。
 * operationId 契约为 question:{action}:{requestId}（无 entityId 段，与 career 的四段格式区分）；
 * AI 失败永不抛 5xx（返回 generated=false），quotaKey=null 的动作（批改/无配额动作）跳过扣减与退款。
 */
@Component
public class QuestionAiGateway {

    private static final Logger log = LoggerFactory.getLogger(QuestionAiGateway.class);
    /** AI 侧失败对外统一话术（调用方按 generated=false 降级展示）。 */
    private static final String AI_UNAVAILABLE = "AI 服务暂不可用，可稍后重试";

    private final UserAiQuotaClient userAiQuotaClient;

    public QuestionAiGateway(UserAiQuotaClient userAiQuotaClient) {
        this.userAiQuotaClient = userAiQuotaClient;
    }

    /**
     * AI 调用结果：generated=false 时 payload 为 null，error 为可展示的降级说明。
     */
    public record AiCallResult(boolean generated, JsonNode payload, String error) {
    }

    /**
     * @param quotaKeyOrNull 配额 key（QuotaKeys 之一）；null 表示该动作不扣配额（AI 批改不扣费）。
     * @param action         动作名，参与 operationId（如 ai-generate / feedback）。
     * @param requestId      幂等请求标识，空值退化为 traceId 再退化为 UUID。
     * @param aiCall         实际 AI 调用，返回 data 节点（调用方自行决定调用哪个端点；
     *                       ai-service 返回 success=false 信封时调用方解包抛 BusinessException，
     *                       与 FeignException 一样视为 AI 失败：退款 + generated=false）。
     */
    public AiCallResult call(String userId, String quotaKeyOrNull, String action,
                             String requestId, String note, Supplier<JsonNode> aiCall) {
        String rid = normalizeRequestId(requestId);
        String operationId = "question:" + action + ":" + rid;
        if (quotaKeyOrNull != null) {
            debit(userId, new AiDebitCommand(operationId, quotaKeyOrNull, note));
        }
        try {
            JsonNode payload = aiCall.get();
            return new AiCallResult(true, payload, null);
        } catch (BusinessException e) {
            // 含 ai-service success=false 信封（调用方 unwrapAi/parseQuestionSet 解包后抛出）：按 AI 失败降级
            log.warn("AI 调用语义失败 action={} rid={} code={}: {}", action, rid, e.getCode(), e.getMessage());
            refundQuietly(userId, operationId, quotaKeyOrNull, note);
            return new AiCallResult(false, null, e.getMessage() == null ? AI_UNAVAILABLE : e.getMessage());
        } catch (FeignException e) {
            log.warn("AI 调用失败 action={} rid={} status={}", action, rid, e.status());
            refundQuietly(userId, operationId, quotaKeyOrNull, note);
            return new AiCallResult(false, null, AI_UNAVAILABLE);
        } catch (Exception e) {
            log.warn("AI 调用异常 action={} rid={}", action, rid, e);
            refundQuietly(userId, operationId, quotaKeyOrNull, note);
            return new AiCallResult(false, null, AI_UNAVAILABLE);
        }
    }

    /** 配额扣减：user-service 以 HTTP 状态返回错误，这里翻译为等价 BusinessException 冒泡。 */
    private void debit(String userId, AiDebitCommand command) {
        try {
            unwrap(userAiQuotaClient.aiDebit(userId, command));
        } catch (FeignException e) {
            if (e.status() == 402) {
                throw BusinessException.paymentRequired("INSUFFICIENT_QUOTA", "可用额度不足");
            }
            if (e.status() == 403) {
                throw BusinessException.forbidden("账号已被停用");
            }
            log.error("AI 配额扣减失败 userId={}: {}", userId, e.getMessage());
            throw new BusinessException(503, "USER_SERVICE_UNAVAILABLE", "用户服务暂不可用");
        }
    }

    /** 退款幂等键 = 扣减 operationId + ":refund"；quotaKey 为空表示本来就没扣，无需退。 */
    private void refundQuietly(String userId, String operationId, String quotaKey, String note) {
        if (quotaKey == null) {
            return;
        }
        try {
            userAiQuotaClient.refundQuietly(userId,
                    new AiDebitCommand(operationId + ":refund", quotaKey, note));
        } catch (Exception e) {
            log.warn("AI 配额退款失败 userId={} operationId={}: {}", userId, operationId, e.getMessage());
        }
    }

    private <T> T unwrap(ApiResponse<T> response) {
        if (response == null || !response.success()) {
            ApiError error = response == null ? null : response.error();
            String code = error == null ? "REMOTE_ERROR" : error.code();
            String message = error == null ? "远程服务返回失败" : error.message();
            throw BusinessException.badRequest(code, message);
        }
        return response.data();
    }

    /** requestId 归一化：空值退化为 traceId，再退化为 UUID，保证 operationId 总是确定可重试。 */
    static String normalizeRequestId(String requestId) {
        if (requestId != null && !requestId.isBlank()) {
            return requestId.trim();
        }
        String traceId = MDC.get("traceId");
        return traceId != null && !traceId.isBlank() ? traceId : UUID.randomUUID().toString();
    }
}
