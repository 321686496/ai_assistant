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

import java.net.SocketTimeoutException;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

/**
 * AI 触发统一网关：配额幂等扣减 → 调用 ai-service → 失败退款并降级。
 * 约束：AI 失败永不抛 5xx（返回 generated=false），状态机不因 AI 卡住；
 * requestId 缺省时取 traceId 再缺省 UUID，保证同一操作重试拿到相同 operationId。
 */
@Component
public class CareerAiGateway {

    private static final Logger log = LoggerFactory.getLogger(CareerAiGateway.class);
    /** AI 侧失败兜底话术（调用方按 generated=false 降级展示）。 */
    private static final String AI_UNAVAILABLE = "AI 服务暂不可用，可稍后重试";
    /** 读超时（模型生成耗时超过 Feign 读取上限）单独提示，避免与配置/鉴权错误混淆。 */
    private static final String AI_TIMEOUT = "AI 生成耗时较长，请稍后重试";
    /** 内部调用令牌不一致时 ai-service 的 /internal/** 会返回 401，提示管理员排查配置而非重试。 */
    private static final String AI_AUTH_FAILED = "AI 服务调用鉴权失败，请联系管理员检查内部令牌配置";
    /** 对外展示的失败原因长度上限，避免把上游错误原文整段塞进简历 error 字段。 */
    private static final int REASON_MAX_LENGTH = 120;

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
            RemoteError remote = remoteError(e);
            log.warn("AI 调用失败 action={} entityId={} status={} code={} message={} timeout={}",
                    action, entityId, e.status(), remote.code(), remote.message(), isTimeout(e));
            refundQuietly(userId, operationId, quotaKeyOrNull, note);
            return new AiCallResult(false, null, userFacingError(e, remote));
        } catch (Exception e) {
            log.warn("AI 调用异常 action={} entityId={}", action, entityId, e);
            refundQuietly(userId, operationId, quotaKeyOrNull, note);
            return new AiCallResult(false, null, isTimeout(e) ? AI_TIMEOUT : AI_UNAVAILABLE);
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

    /**
     * 把 ai-service 的失败响应映射为可展示的原因：
     * 422 降级信封里的 error.code/message 是 Agent 给出的可操作说明（未配置密钥/输出格式异常等），
     * 原实现一律吞成固定文案，导致用户反复重试却看不到真实原因。
     */
    private String userFacingError(FeignException e, RemoteError remote) {
        if (isTimeout(e)) {
            return AI_TIMEOUT;
        }
        if (e.status() == 401 || e.status() == 403) {
            return AI_AUTH_FAILED;
        }
        String message = sanitize(remote.message());
        return switch (remote.code()) {
            case "AI_NOT_CONFIGURED" -> message.isBlank()
                    ? "AI 模型尚未配置：请在「AI 配置管理」启用配置组并填写 API Key 后重试" : message;
            case "AI_PROMPT_MISSING" -> "AI 提示词模板缺失，请联系管理员检查部署";
            case "AI_PARSE_FAILED" -> "AI 返回内容不完整或格式异常，请稍后重试";
            case "AI_UNAVAILABLE", "AI_GENERATION_FAILED", "EMPTY_RESUME_TEXT" ->
                    message.isBlank() ? AI_UNAVAILABLE : message;
            default -> AI_UNAVAILABLE;
        };
    }

    /**
     * 超时可能包在 Feign RetryableException 或底层 SocketTimeoutException 里，沿 cause 链判定；
     * 只认超时信号，避免把连接被拒等其他网络故障误报为「耗时较长」。
     */
    private static boolean isTimeout(Throwable throwable) {
        Throwable current = throwable;
        for (int depth = 0; current != null && depth < 8; depth++) {
            if (current instanceof SocketTimeoutException || current instanceof TimeoutException) {
                return true;
            }
            String message = current.getMessage();
            if (message != null) {
                String lower = message.toLowerCase(Locale.ROOT);
                if (lower.contains("timed out") || lower.contains("timeout")) {
                    return true;
                }
            }
            Throwable cause = current.getCause();
            if (cause == current) {
                break;
            }
            current = cause;
        }
        return false;
    }

    /** 压缩换行与多余空白并截断，保证原因适合直接落库/展示。 */
    private static String sanitize(String raw) {
        if (raw == null) {
            return "";
        }
        String text = raw.replaceAll("\\s+", " ").trim();
        if (text.length() <= REASON_MAX_LENGTH) {
            return text;
        }
        return text.substring(0, REASON_MAX_LENGTH) + "…";
    }

    /** 解析 ai-service 响应体 {"success":false,"error":{"code":...,"message":...}}；非该结构返回空值。 */
    private RemoteError remoteError(FeignException e) {
        String body = e.contentUTF8();
        if (body == null || body.isBlank()) {
            return RemoteError.EMPTY;
        }
        try {
            JsonNode error = objectMapper.readTree(body).path("error");
            if (error.isObject()) {
                return new RemoteError(error.path("code").asText(""), error.path("message").asText(""));
            }
        } catch (Exception ignored) {
            // 非 JSON 响应体（如网关 502 HTML），走兜底文案
        }
        return RemoteError.EMPTY;
    }

    private record RemoteError(String code, String message) {
        private static final RemoteError EMPTY = new RemoteError("", "");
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
