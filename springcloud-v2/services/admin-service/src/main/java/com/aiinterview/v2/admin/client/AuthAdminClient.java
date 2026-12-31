package com.aiinterview.v2.admin.client;

import com.aiinterview.v2.common.api.ApiResponse;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;

@FeignClient(name = "auth-service", path = "/internal/auth/accounts")
public interface AuthAdminClient {
    record Account(String id, String email, String nickname, boolean superAdmin) {}
    record AccountPage(List<Account> items, long total) {}

    @GetMapping("/{id}")
    ApiResponse<Account> account(@PathVariable("id") String id);

    @GetMapping
    ApiResponse<AccountPage> list(@RequestParam("keyword") String keyword, @RequestParam("page") int page,
                                  @RequestParam("size") int size);

    @GetMapping("/super-admin-count")
    ApiResponse<Long> superAdminCount();
}
