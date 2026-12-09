package com.aiinterview.v2.report.client;

import com.aiinterview.v2.common.api.ApiResponse;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

/**
 * 用户额度内部契约：扣减与退款都带 operationId，保证重试幂等。
 */
@FeignClient(name = "user-service", path = "/internal/users")
public interface QuotaClient {

    @PostMapping("/{userId}/quota/debit")
    ApiResponse<QuotaView> debit(@PathVariable("userId") String userId, @RequestBody DebitCommand command);

    @PostMapping("/{userId}/quota/refund")
    ApiResponse<QuotaView> refund(@PathVariable("userId") String userId, @RequestBody DebitCommand command);

    record DebitCommand(String operationId, int minutes, int credits, String note) {
    }

    record QuotaView(int minutes, int reportCredits) {
    }
}
