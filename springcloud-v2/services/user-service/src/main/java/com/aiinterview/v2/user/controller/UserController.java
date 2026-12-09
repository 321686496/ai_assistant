package com.aiinterview.v2.user.controller;

import com.aiinterview.v2.common.api.ApiPaths;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.security.UserContext;
import com.aiinterview.v2.user.dto.DebitRequest;
import com.aiinterview.v2.user.dto.ProfileView;
import com.aiinterview.v2.user.dto.QuotaView;
import com.aiinterview.v2.user.dto.UsageLogView;
import com.aiinterview.v2.user.service.QuotaService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping(ApiPaths.USERS)
public class UserController {

    private final QuotaService quotaService;

    public UserController(QuotaService quotaService) {
        this.quotaService = quotaService;
    }

    @GetMapping("/me")
    public ApiResponse<ProfileView> me() {
        return ApiResponse.ok(quotaService.profile(UserContext.requireUserId()));
    }

    @PatchMapping("/me")
    public ApiResponse<ProfileView> rename(@Valid @RequestBody RenameRequest request) {
        return ApiResponse.ok(quotaService.rename(UserContext.requireUserId(), request.nickname()));
    }

    @GetMapping("/quota")
    public ApiResponse<QuotaView> quota() {
        ProfileView profile = quotaService.profile(UserContext.requireUserId());
        return ApiResponse.ok(new QuotaView(profile.quotaMinutes(), profile.reportCredits()));
    }

    @PostMapping("/quota/check")
    public ApiResponse<Map<String, Object>> check() {
        quotaService.assertCanStart(UserContext.requireUserId());
        return ApiResponse.ok(Map.of("allowed", true));
    }

    @PostMapping("/quota/debit")
    public ApiResponse<QuotaView> debit(@Valid @RequestBody DebitRequest request) {
        return ApiResponse.ok(quotaService.debit(UserContext.requireUserId(), request));
    }

    @PostMapping("/quota/refund")
    public ApiResponse<QuotaView> refund(@Valid @RequestBody DebitRequest request) {
        return ApiResponse.ok(quotaService.refund(UserContext.requireUserId(), request));
    }

    @GetMapping("/usage-logs")
    public ApiResponse<List<UsageLogView>> usageLogs(@RequestParam(defaultValue = "50") int limit) {
        return ApiResponse.ok(quotaService.usageLogs(UserContext.requireUserId(), limit));
    }

    public record RenameRequest(@NotBlank @Size(max = 64) String nickname) {
    }
}
