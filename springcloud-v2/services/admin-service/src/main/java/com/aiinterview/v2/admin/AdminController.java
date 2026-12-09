package com.aiinterview.v2.admin;

import com.aiinterview.v2.admin.client.AiAdminClient;
import com.aiinterview.v2.admin.client.InterviewAdminClient;
import com.aiinterview.v2.admin.client.PaymentAdminClient;
import com.aiinterview.v2.admin.client.ReportAdminClient;
import com.aiinterview.v2.admin.client.UserAdminClient;
import com.aiinterview.v2.admin.dto.AdminPlanCommand;
import com.aiinterview.v2.admin.dto.AdminPlanView;
import com.aiinterview.v2.admin.dto.AdminUpdateRequest;
import com.aiinterview.v2.admin.dto.AiConfigCommand;
import com.aiinterview.v2.admin.dto.AiConfigView;
import com.aiinterview.v2.admin.dto.ConfigValueRequest;
import com.aiinterview.v2.admin.dto.OverviewView;
import com.aiinterview.v2.admin.dto.PageView;
import com.aiinterview.v2.admin.dto.PlanToggleRequest;
import com.aiinterview.v2.admin.dto.ProfileView;
import com.aiinterview.v2.admin.dto.ScenarioCommand;
import com.aiinterview.v2.admin.dto.ScenarioView;
import com.aiinterview.v2.admin.dto.UsageLogView;
import com.aiinterview.v2.admin.service.AdminOverviewService;
import com.aiinterview.v2.admin.service.SystemConfigService;
import com.aiinterview.v2.common.api.ApiPaths;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.security.UserContext;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 管理后台对外聚合接口，所有入口都要求管理员身份。
 */
@RestController
@RequestMapping(ApiPaths.ADMIN)
public class AdminController {

    private final UserAdminClient userAdminClient;
    private final InterviewAdminClient interviewAdminClient;
    private final ReportAdminClient reportAdminClient;
    private final AiAdminClient aiAdminClient;
    private final PaymentAdminClient paymentAdminClient;
    private final AdminOverviewService overviewService;
    private final SystemConfigService configService;

    public AdminController(UserAdminClient userAdminClient, InterviewAdminClient interviewAdminClient,
                           ReportAdminClient reportAdminClient, AiAdminClient aiAdminClient,
                           PaymentAdminClient paymentAdminClient,
                           AdminOverviewService overviewService, SystemConfigService configService) {
        this.userAdminClient = userAdminClient;
        this.interviewAdminClient = interviewAdminClient;
        this.reportAdminClient = reportAdminClient;
        this.aiAdminClient = aiAdminClient;
        this.paymentAdminClient = paymentAdminClient;
        this.overviewService = overviewService;
        this.configService = configService;
    }

    @GetMapping("/overview")
    public ApiResponse<OverviewView> overview() {
        UserContext.requireAdmin();
        return ApiResponse.ok(overviewService.overview());
    }

    @GetMapping("/users")
    public ApiResponse<PageView<ProfileView>> users(@RequestParam(defaultValue = "") String keyword,
                                                    @RequestParam(defaultValue = "0") int page,
                                                    @RequestParam(defaultValue = "20") int size) {
        UserContext.requireAdmin();
        return userAdminClient.list(keyword, page, size);
    }

    @GetMapping("/users/{id}")
    public ApiResponse<ProfileView> user(@PathVariable String id) {
        UserContext.requireAdmin();
        return userAdminClient.profile(id);
    }

    @PatchMapping("/users/{id}")
    public ApiResponse<ProfileView> updateUser(@PathVariable String id,
                                               @RequestBody AdminUpdateRequest request) {
        UserContext.requireAdmin();
        return userAdminClient.update(id, request);
    }

    @GetMapping("/users/{id}/usage-logs")
    public ApiResponse<List<UsageLogView>> usageLogs(@PathVariable String id,
                                                     @RequestParam(defaultValue = "50") int limit) {
        UserContext.requireAdmin();
        return userAdminClient.usageLogs(id, limit);
    }

    @GetMapping("/scenarios")
    public ApiResponse<List<ScenarioView>> scenarios() {
        UserContext.requireAdmin();
        return interviewAdminClient.scenarios();
    }

    @PostMapping("/scenarios")
    public ApiResponse<ScenarioView> createScenario(@Valid @RequestBody ScenarioCommand command) {
        UserContext.requireAdmin();
        return interviewAdminClient.createScenario(command);
    }

    @PutMapping("/scenarios/{id}")
    public ApiResponse<ScenarioView> updateScenario(@PathVariable String id,
                                                    @Valid @RequestBody ScenarioCommand command) {
        UserContext.requireAdmin();
        return interviewAdminClient.updateScenario(id, command);
    }

    @DeleteMapping("/scenarios/{id}")
    public ApiResponse<Map<String, Object>> deleteScenario(@PathVariable String id) {
        UserContext.requireAdmin();
        return interviewAdminClient.deleteScenario(id);
    }

    @GetMapping("/plans")
    public ApiResponse<List<AdminPlanView>> plans() {
        UserContext.requireAdmin();
        return paymentAdminClient.plans();
    }

    @PutMapping("/plans/{code}")
    public ApiResponse<AdminPlanView> savePlan(@PathVariable String code,
                                               @Valid @RequestBody AdminPlanCommand command) {
        UserContext.requireAdmin();
        return paymentAdminClient.savePlan(code, command);
    }

    @PatchMapping("/plans/{code}")
    public ApiResponse<AdminPlanView> togglePlan(@PathVariable String code,
                                                 @RequestBody PlanToggleRequest request) {
        UserContext.requireAdmin();
        return paymentAdminClient.togglePlan(code, request);
    }

    @GetMapping("/reports/{interviewId}")
    public ApiResponse<JsonNode> report(@PathVariable String interviewId) {
        UserContext.requireAdmin();
        try {
            return reportAdminClient.get(interviewId);
        } catch (Exception e) {
            // 报表服务为可选依赖，失败时静默返回空数据。
            return ApiResponse.ok(null);
        }
    }

    @GetMapping("/config")
    public ApiResponse<Map<String, Object>> config() {
        UserContext.requireAdmin();
        Map<String, Object> result = new LinkedHashMap<>(configService.all());
        try {
            ApiResponse<AiConfigView> ai = aiAdminClient.getConfig();
            result.put("ai", ai == null ? null : ai.data());
        } catch (Exception e) {
            // AI 配置透传失败不影响系统配置读取。
            result.put("ai", null);
        }
        return ApiResponse.ok(result);
    }

    @PutMapping("/config/{key}")
    public ApiResponse<Map<String, Object>> updateConfig(@PathVariable String key,
                                                         @RequestBody ConfigValueRequest request) {
        UserContext.requireAdmin();
        configService.upsert(key, request.value());
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("key", key);
        result.put("value", request.value() == null ? "" : request.value());
        return ApiResponse.ok(result);
    }

    @GetMapping("/ai/config")
    public ApiResponse<AiConfigView> aiConfig() {
        UserContext.requireAdmin();
        return aiAdminClient.getConfig();
    }

    @PutMapping("/ai/config")
    public ApiResponse<AiConfigView> updateAiConfig(@RequestBody AiConfigCommand command) {
        UserContext.requireAdmin();
        return aiAdminClient.updateConfig(command);
    }
}
