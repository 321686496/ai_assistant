package com.aiinterview.v2.user.controller;

import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.user.dto.AdminUpdateRequest;
import com.aiinterview.v2.user.dto.AiDebitRequest;
import com.aiinterview.v2.user.dto.AiQuotaView;
import com.aiinterview.v2.user.dto.GrantRequest;
import com.aiinterview.v2.user.dto.PageView;
import com.aiinterview.v2.user.dto.ProfileSyncRequest;
import com.aiinterview.v2.user.dto.ProfileView;
import com.aiinterview.v2.user.dto.QuotaView;
import com.aiinterview.v2.user.dto.DebitRequest;
import com.aiinterview.v2.user.dto.UsageLogView;
import com.aiinterview.v2.user.service.QuotaService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * 仅供服务间调用，需携带 X-Internal-Token。
 */
@RestController
@RequestMapping("/internal/users")
public class InternalUserController {

    private final QuotaService quotaService;

    public InternalUserController(QuotaService quotaService) {
        this.quotaService = quotaService;
    }

    @PostMapping("/sync")
    public ApiResponse<ProfileView> sync(@Valid @RequestBody ProfileSyncRequest request) {
        return ApiResponse.ok(quotaService.sync(request));
    }

    @PostMapping("/account-statuses")
    public ApiResponse<Map<String, Boolean>> accountStatuses(@RequestBody List<String> ids) {
        if (ids.size() > 100 || ids.stream().anyMatch(id -> id == null || id.isBlank() || id.length() > 36)) {
            throw com.aiinterview.v2.common.error.BusinessException.badRequest("INVALID_ACCOUNT_IDS", "账号列表无效");
        }
        return ApiResponse.ok(quotaService.accountStatuses(ids));
    }

    @GetMapping("/{id}")
    public ApiResponse<ProfileView> profile(@PathVariable String id) {
        return ApiResponse.ok(quotaService.profile(id));
    }

    @GetMapping
    public ApiResponse<PageView<ProfileView>> list(@RequestParam(defaultValue = "") String keyword,
                                                   @RequestParam(defaultValue = "0") int page,
                                                   @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.ok(quotaService.search(keyword, page, size));
    }

    @PatchMapping("/{id}")
    public ApiResponse<ProfileView> update(@PathVariable String id, @RequestBody AdminUpdateRequest request) {
        return ApiResponse.ok(quotaService.adminUpdate(id, request));
    }

    @PostMapping("/{id}/grants")
    public ApiResponse<ProfileView> grant(@PathVariable String id, @Valid @RequestBody GrantRequest request) {
        GrantRequest normalized = new GrantRequest(id, request.plan(), request.durationDays(),
                request.minutes(), request.credits(), request.resumeParseCredits(), request.refId());
        return ApiResponse.ok(quotaService.grant(normalized));
    }

    /**
     * 面试/报告开始前的额度预检，额度不足返回 402。
     */
    @PostMapping("/{id}/quota/check")
    public ApiResponse<QuotaView> check(@PathVariable String id) {
        quotaService.assertCanStart(id);
        return ApiResponse.ok(quotaService.profile(id).quota());
    }

    /**
     * 幂等扣减：operationId 相同的重复请求直接返回首次结果。
     */
    @PostMapping("/{id}/quota/debit")
    public ApiResponse<QuotaView> debit(@PathVariable String id, @Valid @RequestBody DebitRequest request) {
        return ApiResponse.ok(quotaService.debit(id, request));
    }

    /**
     * 幂等退款：用于结算失败补偿。
     */
    @PostMapping("/{id}/quota/refund")
    public ApiResponse<QuotaView> refund(@PathVariable String id, @Valid @RequestBody DebitRequest request) {
        return ApiResponse.ok(quotaService.refund(id, request));
    }

    /**
     * AI 动作幂等扣减：quotaKey 见 QuotaKeys，每次扣 1 credit。
     */
    @PostMapping("/{id}/quota/ai-debit")
    public ApiResponse<AiQuotaView> aiDebit(@PathVariable String id, @Valid @RequestBody AiDebitRequest request) {
        return ApiResponse.ok(quotaService.aiDebit(id, request));
    }

    /**
     * AI 失败补偿退款（幂等键 = 扣减 operationId + ":refund"）。
     */
    @PostMapping("/{id}/quota/ai-refund")
    public ApiResponse<AiQuotaView> aiRefund(@PathVariable String id, @Valid @RequestBody AiDebitRequest request) {
        return ApiResponse.ok(quotaService.aiRefund(id, request));
    }

    /**
     * AI 动作调用量统计（按 quotaKey 聚合），后台管道统计消费。
     */
    @GetMapping("/ai-usage-stats")
    public ApiResponse<Map<String, Long>> aiUsageStats() {
        return ApiResponse.ok(quotaService.aiUsageStats());
    }

    @GetMapping("/{id}/usage-logs")
    public ApiResponse<List<UsageLogView>> usageLogs(@PathVariable String id,
                                                     @RequestParam(defaultValue = "50") int limit) {
        return ApiResponse.ok(quotaService.usageLogs(id, limit));
    }

    @GetMapping("/stats")
    public ApiResponse<Map<String, Object>> stats() {
        return ApiResponse.ok(quotaService.stats());
    }

    @GetMapping("/stats/daily")
    public ApiResponse<Map<String, Long>> daily(@RequestParam Instant start, @RequestParam Instant end) {
        return ApiResponse.ok(quotaService.dailyRegistrations(start, end));
    }
}
