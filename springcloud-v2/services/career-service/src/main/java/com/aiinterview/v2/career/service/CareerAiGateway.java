package com.aiinterview.v2.career.service;

import com.aiinterview.v2.common.api.ApiError;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.common.feign.client.AiCareerClient;
import com.aiinterview.v2.common.feign.client.UserAiQuotaClient;
import com.aiinterview.v2.common.feign.client.UserAiQuotaClient.AiDebitCommand;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import feign.FeignException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;

import java.util.UUID;
import java.util.function.Supplier;

/**
 * AI 触发统一网关：配额幂等扣减 → 调用 ai-service → 失败退款并降级。
 * 约束：AI 失败永不抛 5xx（返回 generated=false），状态机不因 AI 卡住；
 * requestId 缺省时取 traceId 再缺省 UUID，保证同一操作重试拿到相同 operationId。
 */
@Component
public class CareerAiGateway {

    private static final Logger log = LoggerFactory.getLogger(CareerAiGateway.class);
    /** AI 侧失败对外统一话术（调用方按 generated=false 降级展示）。 */
    private static final String AI_UNAVAILABLE = "AI 服务暂不可用，可稍后重试";

    /** 供测试断言最近一次 operationId（生产路径不读）。 */
    private static volatile String lastOperationId;

    private final AiCareerClient aiCareerClient;
    private final UserAiQuotaClient userAiQuotaClient;
    private final ObjectMapper objectMapper;

    public CareerAiGateway(AiCareerClient aiCareerClient, UserAiQuotaClient userAiQuotaClient,
                           ObjectMapper objectMapper) {
        this.aiCareerClient = aiCareerClient;
        this.userAiQuotaClient = userAiQuotaClient;
        this.objectMapper = objectMapper;
    }

    /**
     * AI 调用结果：generated=false 时 payload 为 null，error 为可展示的降级说明。
     */
    public record AiCallResult(boolean generated, JsonNode payload, String error) {
    }

    /**
     * @param quotaKeyOrNull 配额 key（QuotaKeys 之一）；null 表示该动作不扣配额（JD 分析/轮次提纲）。
     * @param action         动作名，参与 operationId（如 offer-compare）。
     * @param entityId       业务实体标识，参与 operationId（多个实体用逗号拼接）。
     * @param aiCall         实际 AI 调用，返回 data 节点（调用方自行决定调用哪个 Agent）。
     */
    public AiCallResult call(String userId, String quotaKeyOrNull, String action,
                             String entityId, String requestId, String note, Supplier<JsonNode> aiCall) {
        String rid = normalizeRequestId(requestId);
        String operationId = "career:" + action + ":" + entityId + ":" + rid;
        lastOperationId = operationId;
        if (quotaKeyOrNull != null) {
            debit(userId, new AiDebitCommand(operationId, quotaKeyOrNull, note));
        }
        try {
            JsonNode payload = aiCall.get();
            return new AiCallResult(true, payload, null);
        } catch (BusinessException e) {
            // AI 网关语义性错误（如提示词/降级占位）同样按失败处理
            log.warn("AI 调用返回业务错误 action={} entityId={} code={}: {}",
                    action, entityId, e.getCode(), e.getMessage());
            refundQuietly(userId, operationId, quotaKeyOrNull, note);
            return new AiCallResult(false, null, e.getMessage() == null ? AI_UNAVAILABLE : e.getMessage());
        } catch (FeignException e) {
            log.warn("AI 调用失败 action={} entityId={} status={} {}",
                    action, entityId, e.status(), remoteError(e));
            refundQuietly(userId, operationId, quotaKeyOrNull, note);
            return new AiCallResult(false, null, AI_UNAVAILABLE);
        } catch (Exception e) {
            log.warn("AI 调用异常 action={} entityId={}", action, entityId, e);
            refundQuietly(userId, operationId, quotaKeyOrNull, note);
            return new AiCallResult(false, null, AI_UNAVAILABLE);
        }
    }

    /** 最近一次 call 生成的 operationId（仅测试观测用）。 */
    static String lastOperationId() {
        return lastOperationId;
    }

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

    /** 尽力解析 ai-service 返回体中的 code/message，仅用于日志。 */
    private String remoteError(FeignException e) {
        String body = e.contentUTF8();
        if (body == null || body.isBlank()) {
            return "响应体为空";
        }
        try {
            JsonNode error = objectMapper.readTree(body).path("error");
            if (!error.isMissingNode()) {
                return "code=" + error.path("code").asText("") + " message=" + error.path("message").asText("");
            }
        } catch (Exception ignored) {
            // 非 JSON 响应体，直接回显原文
        }
        return body;
    }

    /**
     * requestId 归一化：空值退化为 traceId，再退化为 UUID，保证 operationId 总是非空。
     */
    static String normalizeRequestId(String requestId) {
        if (requestId != null && !requestId.isBlank()) {
            return requestId.trim();
        }
        String traceId = MDC.get("traceId");
        return traceId != null && !traceId.isBlank() ? traceId : UUID.randomUUID().toString();
    }
}
