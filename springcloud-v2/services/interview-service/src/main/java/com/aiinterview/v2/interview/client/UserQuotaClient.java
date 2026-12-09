package com.aiinterview.v2.interview.client;

import com.aiinterview.v2.common.api.ApiResponse;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

/**
 * 调用用户服务的内部额度接口，统一携带 X-Internal-Token。
 */
@FeignClient(name = "user-service", path = "/internal/users")
public interface UserQuotaClient {

    @PostMapping("/{id}/quota/check")
    ApiResponse<QuotaPayload> check(@PathVariable("id") String userId);

    @PostMapping("/{id}/quota/debit")
    ApiResponse<QuotaPayload> debit(@PathVariable("id") String userId, @RequestBody DebitCommand command);

    @PostMapping("/{id}/quota/refund")
    ApiResponse<QuotaPayload> refund(@PathVariable("id") String userId, @RequestBody DebitCommand command);

    record QuotaPayload(int minutes, int reportCredits) {
    }

    record DebitCommand(String operationId, int minutes, int credits, String note) {
    }
}
