package com.aiinterview.v2.admin;

import com.aiinterview.v2.admin.client.CareerAdminClient;
import com.aiinterview.v2.admin.client.InterviewAdminClient;
import com.aiinterview.v2.admin.client.PaymentAdminClient;
import com.aiinterview.v2.admin.client.QuestionAdminClient;
import com.aiinterview.v2.admin.client.ReportAdminClient;
import com.aiinterview.v2.admin.client.UserAdminClient;
import com.aiinterview.v2.admin.dto.AdminPlanCommand;
import com.aiinterview.v2.admin.dto.AdminPlanView;
import com.aiinterview.v2.admin.dto.AdminUpdateRequest;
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
    private final PaymentAdminClient paymentAdminClient;
    private final AdminOverviewService overviewService;
    private final SystemConfigService configService;
    private final CareerAdminClient careerAdminClient;
    private final QuestionAdminClient questionAdminClient;

    public AdminController(UserAdminClient userAdminClient, InterviewAdminClient interviewAdminClient,
                           ReportAdminClient reportAdminClient,
                           PaymentAdminClient paymentAdminClient,
                           AdminOverviewService overviewService, SystemConfigService configService,
                           CareerAdminClient careerAdminClient, QuestionAdminClient questionAdminClient) {
        this.userAdminClient = userAdminClient;
        this.interviewAdminClient = interviewAdminClient;
        this.reportAdminClient = reportAdminClient;
        this.paymentAdminClient = paymentAdminClient;
        this.overviewService = overviewService;
        this.configService = configService;
        this.careerAdminClient = careerAdminClient;
        this.questionAdminClient = questionAdminClient;
    }

    @GetMapping("/overview")
    public ApiResponse<OverviewView> overview() {
        UserContext.requireAdmin();
        return ApiResponse.ok(overviewService.overview());
    }

    /**
     * 管道只读统计（申请状态分布等）；career-service 不可用时降级为 available=false。
     */
    @GetMapping("/career/stats")
    public ApiResponse<Map<String, Object>> careerStats() {
        UserContext.requireAdmin();
        try {
            return ApiResponse.ok(careerAdminClient.stats().data());
        } catch (Exception e) {
            return ApiResponse.ok(Map.of("available", false));
        }
    }

    /**
     * 题库列表（分页），原样透传 question-service 的 QuestionPageView。
     */
    @GetMapping("/questions")
    public ApiResponse<JsonNode> questions(@RequestParam(required = false) String status,
                                           @RequestParam(required = false) String type,
                                           @RequestParam(required = false) String category,
                                           @RequestParam(required = false) String keyword,
                                           @RequestParam(defaultValue = "0") int page,
                                           @RequestParam(defaultValue = "20") int size) {
        UserContext.requireAdmin();
        return questionAdminClient.list(status, type, category, keyword, page, size);
    }

    @PostMapping("/questions")
    public ApiResponse<JsonNode> createQuestion(@RequestBody JsonNode body) {
        UserContext.requireAdmin();
        return questionAdminClient.create(body);
    }

    @GetMapping("/questions/{id}")
    public ApiResponse<JsonNode> question(@PathVariable String id) {
        UserContext.requireAdmin();
        return questionAdminClient.get(id);
    }

    @PatchMapping("/questions/{id}")
    public ApiResponse<JsonNode> updateQuestion(@PathVariable String id, @RequestBody JsonNode body) {
        UserContext.requireAdmin();
        return questionAdminClient.update(id, body);
    }

    @DeleteMapping("/questions/{id}")
    public ApiResponse<Map<String, Object>> deleteQuestion(@PathVariable String id) {
        UserContext.requireAdmin();
        return questionAdminClient.delete(id);
    }

    @PostMapping("/questions/{id}/publish")
    public ApiResponse<JsonNode> publishQuestion(@PathVariable String id) {
        UserContext.requireAdmin();
        return questionAdminClient.publish(id);
    }

    @PostMapping("/questions/{id}/disable")
    public ApiResponse<JsonNode> disableQuestion(@PathVariable String id) {
        UserContext.requireAdmin();
        return questionAdminClient.disable(id);
    }

    @GetMapping("/questions/stats")
    public ApiResponse<JsonNode> questionStats() {
        UserContext.requireAdmin();
        return questionAdminClient.stats();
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
}
