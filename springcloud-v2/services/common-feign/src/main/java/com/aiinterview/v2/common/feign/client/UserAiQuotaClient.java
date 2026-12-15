package com.aiinterview.v2.common.feign.client;

import com.aiinterview.v2.common.api.ApiResponse;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

import java.util.Map;

/**
 * user-service AI 动作配额契约：每次 AI 动作固定扣 1 次 credit（reportCredits 池），
 * quotaKey 见 common 模块 QuotaKeys；operationId 幂等，重复请求返回首次结果。
 */
@FeignClient(name = "user-service", path = "/internal/users")
public interface UserAiQuotaClient {

    @PostMapping("/{id}/quota/ai-debit")
    ApiResponse<AiQuotaPayload> aiDebit(@PathVariable("id") String userId,
                                        @RequestBody AiDebitCommand command);

    /**
     * AI 失败补偿退款：operationId 需带 ":refund" 后缀；退款失败仅由调用方记日志，不阻断主流程。
     */
    @PostMapping("/{id}/quota/ai-refund")
    ApiResponse<AiQuotaPayload> refundQuietly(@PathVariable("id") String userId,
                                              @RequestBody AiDebitCommand command);

    /** 按 quotaKey 聚合的 AI 动作调用量（后台统计用）。 */
    @GetMapping("/ai-usage-stats")
    ApiResponse<Map<String, Long>> aiUsageStats();

    /** operationId 幂等键；quotaKey 必须属于 QuotaKeys.ALL。 */
    record AiDebitCommand(String operationId, String quotaKey, String note) {
    }

    /** credits 为扣减后的剩余 credit 余额；quotaKey 回显本次扣减项。 */
    record AiQuotaPayload(int credits, String quotaKey) {
    }
}
