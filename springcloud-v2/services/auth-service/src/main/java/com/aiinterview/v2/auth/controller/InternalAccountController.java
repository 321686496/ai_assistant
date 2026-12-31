package com.aiinterview.v2.auth.controller;

import com.aiinterview.v2.auth.entity.UserAccount;
import com.aiinterview.v2.auth.repository.UserAccountRepository;
import com.aiinterview.v2.common.api.ApiResponse;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Locale;

@RestController
@RequestMapping("/internal/auth/accounts")
public class InternalAccountController {
    private final UserAccountRepository accounts;

    public InternalAccountController(UserAccountRepository accounts) {
        this.accounts = accounts;
    }

    public record Account(String id, String email, String nickname, boolean superAdmin) {
        static Account of(UserAccount account) {
            return new Account(account.getId(), account.getEmail(), account.getNickname(),
                    "ADMIN".equalsIgnoreCase(account.getRole()));
        }
    }

    public record AccountPage(List<Account> items, long total) {}

    @GetMapping("/{id}")
    public ApiResponse<Account> account(@PathVariable String id) {
        return ApiResponse.ok(accounts.findById(id).map(Account::of).orElse(null));
    }

    @GetMapping
    public ApiResponse<AccountPage> list(@RequestParam String keyword, @RequestParam int page, @RequestParam int size) {
        String term = keyword.strip().toLowerCase(Locale.ROOT).replace("!", "!!").replace("%", "!%").replace("_", "!_");
        var result = accounts.searchForAdministration("%" + term + "%", PageRequest.of(Math.max(0, page),
                Math.clamp(size, 1, 100), Sort.by(Sort.Order.desc("createdAt"), Sort.Order.asc("id"))));
        return ApiResponse.ok(new AccountPage(result.stream().map(Account::of).toList(), result.getTotalElements()));
    }

    @GetMapping("/super-admin-count")
    public ApiResponse<Long> superAdminCount() {
        return ApiResponse.ok(accounts.countByRoleIgnoreCase("ADMIN"));
    }
}
