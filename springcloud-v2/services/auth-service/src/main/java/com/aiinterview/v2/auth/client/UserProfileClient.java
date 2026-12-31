package com.aiinterview.v2.auth.client;

import com.aiinterview.v2.common.api.ApiResponse;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

import java.time.Instant;

/**
 * 注册/登录后把展示信息同步到 user-service；登录时读取套餐与额度用于前端展示。
 */
@FeignClient(name = "user-service", path = "/internal/users")
public interface UserProfileClient {

    @PostMapping("/sync")
    void sync(@RequestBody ProfileSyncCommand command);

    @GetMapping("/{id}")
    ApiResponse<ProfilePayload> profile(@PathVariable("id") String id);

    record ProfileSyncCommand(String userId, String email, String nickname, String role) {
    }

    record ProfilePayload(String id, String email, String nickname, String plan, Instant planExpiresAt,
                          int quotaMinutes, int reportCredits, int resumeParseCredits, boolean admin) {
    }
}
