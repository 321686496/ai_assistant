package com.aiinterview.v2.payment.client;

import com.aiinterview.v2.common.api.ApiResponse;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

/**
 * 用户权益内部契约：refId 作为幂等键，支付回调只发放一次。
 */
@FeignClient(name = "user-service", path = "/internal/users")
public interface UserClient {

    @PostMapping("/{userId}/grants")
    ApiResponse<Object> grant(@PathVariable("userId") String userId, @RequestBody GrantCommand command);

    record GrantCommand(String userId, String plan, Integer durationDays, int minutes, int credits,
                        int resumeParseCredits, String refId) {
    }
}
