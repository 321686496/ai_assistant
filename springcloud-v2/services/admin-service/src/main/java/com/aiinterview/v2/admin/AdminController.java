package com.aiinterview.v2.admin;

import com.aiinterview.v2.admin.client.CareerAdminClient;
import com.aiinterview.v2.admin.client.InterviewAdminClient;
import com.aiinterview.v2.admin.client.PaymentAdminClient;
import com.aiinterview.v2.admin.client.QuestionAdminClient;
import com.aiinterview.v2.admin.client.ReportAdminClient;
import com.aiinterview.v2.admin.client.UserAdminClient;
import com.aiinterview.v2.admin.dto.AdminPlanCommand;
import com.aiinterview.v2.admin.dto.AdminPlanView;
import com.aiinterview.v2.admin.dto.AdminTrendsView;
import com.aiinterview.v2.admin.dto.AdminUpdateRequest;
import com.aiinterview.v2.admin.dto.ConfigValueRequest;
import com.aiinterview.v2.admin.dto.OverviewView;
import com.aiinterview.v2.admin.dto.PageView;
import com.aiinterview.v2.admin.dto.PlanToggleRequest;
import com.aiinterview.v2.admin.dto.ProfileView;
import com.aiinterview.v2.admin.dto.ScenarioCommand;
import com.aiinterview.v2.admin.dto.ScenarioView;
import com.aiinterview.v2.admin.dto.UsageLogView;
import com.aiinterview.v2.admin.service.AdminAccessService;
import com.aiinterview.v2.admin.service.AdminOverviewService;
import com.aiinterview.v2.admin.service.SystemConfigService;
import com.aiinterview.v2.common.api.ApiPaths;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.security.AdminPermission;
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

    private static final java.util.Set<String> DELEGATED_CONFIG = java.util.Set.of("environment", "storage", "kb_retrieval_mode");

    private final UserAdminClient userAdminClient;
    private final InterviewAdminClient interviewAdminClient;
    private final ReportAdminClient reportAdminClient;
    private final PaymentAdminClient paymentAdminClient;
    private final AdminOverviewService overviewService;
    private final SystemConfigService configService;
    private final CareerAdminClient careerAdminClient;
    private final QuestionAdminClient questionAdminClient;
    private final AdminAccessService adminAccess;

    public AdminController(UserAdminClient userAdminClient, InterviewAdminClient interviewAdminClient,
                           ReportAdminClient reportAdminClient,
                           PaymentAdminClient paymentAdminClient,
                           AdminOverviewService overviewService, SystemConfigService configService,
                           CareerAdminClient careerAdminClient, QuestionAdminClient questionAdminClient,
                           AdminAccessService adminAccess) {
        this.userAdminClient = userAdminClient;
        this.interviewAdminClient = interviewAdminClient;
        this.reportAdminClient = reportAdminClient;
        this.paymentAdminClient = paymentAdminClient;
        this.overviewService = overviewService;
        this.configService = configService;
        this.careerAdminClient = careerAdminClient;
        this.questionAdminClient = questionAdminClient;
        this.adminAccess = adminAccess;
    }

    @GetMapping("/overview")
    public ApiResponse<OverviewView> overview() {
        UserContext.requirePermission(AdminPermission.OVERVIEW_READ);
        return ApiResponse.ok(overviewService.overview());
    }

    @GetMapping("/statistics/trends")
    public ApiResponse<AdminTrendsView> trends(@RequestParam(defaultValue = "7") int days) {
        UserContext.requirePermission(AdminPermission.OVERVIEW_READ);
        return ApiResponse.ok(overviewService.trends(days));
    }

    /**
     * 管道只读统计（申请状态分布等）；career-service 不可用时降级为 available=false。
     */
    @GetMapping("/career/stats")
    public ApiResponse<Map<String, Object>> careerStats() {
        UserContext.requirePermission(AdminPermission.OVERVIEW_READ);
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
                                           @RequestParam(defaultValue = "20") int size,
                                           @RequestParam(required = false) String categoryId,
                                           @RequestParam(required = false) String difficulty,
                                           @RequestParam(required = false) String source) {
        UserContext.requirePermission(AdminPermission.QUESTIONS_READ);
        return questionAdminClient.list(status, type, category, keyword, page, size, categoryId, difficulty, source);
    }

    @GetMapping("/questions/categories")
    public ApiResponse<JsonNode> questionCategories() {
        return questionManagement(AdminPermission.QUESTIONS_READ, questionAdminClient::categories);
    }

    @PostMapping("/questions/categories")
    public ApiResponse<JsonNode> createQuestionCategory(@RequestBody JsonNode body) {
        return questionManagement(AdminPermission.QUESTIONS_WRITE, () -> questionAdminClient.createCategory(body));
    }

    @PatchMapping("/questions/categories/{id}")
    public ApiResponse<JsonNode> renameQuestionCategory(@PathVariable String id, @RequestBody JsonNode body) {
        return questionManagement(AdminPermission.QUESTIONS_WRITE, () -> questionAdminClient.renameCategory(id, body));
    }

    @DeleteMapping("/questions/categories/{id}")
    public ApiResponse<JsonNode> deleteQuestionCategory(@PathVariable String id) {
        return questionManagement(AdminPermission.QUESTIONS_WRITE, () -> questionAdminClient.deleteCategory(id));
    }

    @PostMapping("/questions/ai-preview")
    public ApiResponse<JsonNode> previewQuestions(@RequestBody JsonNode body) {
        return questionManagement(AdminPermission.QUESTIONS_WRITE, () -> questionAdminClient.preview(UserContext.requireUserId(), body));
    }

    @PostMapping("/questions/ai-import")
    public ApiResponse<JsonNode> importQuestions(@RequestBody JsonNode body) {
        return questionManagement(AdminPermission.QUESTIONS_WRITE, () -> questionAdminClient.importDrafts(UserContext.requireUserId(), body));
    }

    private ApiResponse<JsonNode> questionManagement(AdminPermission permission, java.util.function.Supplier<ApiResponse<JsonNode>> action) {
        UserContext.requirePermission(permission);
        try {
            return action.get();
        } catch (feign.FeignException e) {
            var fallback = new com.aiinterview.v2.common.error.BusinessException(502, "QUESTION_SERVICE_UNAVAILABLE", "题库服务暂不可用，请稍后重试");
            if (e.status() != 400 && e.status() != 404 && e.status() != 409 && e.status() != 502) throw fallback;
            JsonNode error;
            try {
                error = new com.fasterxml.jackson.databind.ObjectMapper().readTree(e.contentUTF8()).path("error");
            } catch (com.fasterxml.jackson.core.JsonProcessingException ex) {
                throw fallback;
            }
            if (!error.hasNonNull("message")) throw fallback;
            throw new com.aiinterview.v2.common.error.BusinessException(e.status(), error.path("code").asText("QUESTION_ERROR"),
                    error.path("message").asText());
        }
    }

    @PostMapping("/questions")
    public ApiResponse<JsonNode> createQuestion(@RequestBody JsonNode body) {
        UserContext.requirePermission(AdminPermission.QUESTIONS_WRITE);
        return questionAdminClient.create(body);
    }

    @GetMapping("/questions/{id}")
    public ApiResponse<JsonNode> question(@PathVariable String id) {
        UserContext.requirePermission(AdminPermission.QUESTIONS_READ);
        return questionAdminClient.get(id);
    }

    @PatchMapping("/questions/{id}")
    public ApiResponse<JsonNode> updateQuestion(@PathVariable String id, @RequestBody JsonNode body) {
        return questionManagement(AdminPermission.QUESTIONS_WRITE, () -> questionAdminClient.update(id, body));
    }

    @DeleteMapping("/questions/{id}")
    public ApiResponse<Map<String, Object>> deleteQuestion(@PathVariable String id) {
        UserContext.requirePermission(AdminPermission.QUESTIONS_WRITE);
        return questionAdminClient.delete(id);
    }

    @PostMapping("/questions/{id}/publish")
    public ApiResponse<JsonNode> publishQuestion(@PathVariable String id) {
        UserContext.requirePermission(AdminPermission.QUESTIONS_WRITE);
        return questionAdminClient.publish(id);
    }

    @PostMapping("/questions/{id}/disable")
    public ApiResponse<JsonNode> disableQuestion(@PathVariable String id) {
        UserContext.requirePermission(AdminPermission.QUESTIONS_WRITE);
        return questionAdminClient.disable(id);
    }

    @GetMapping("/questions/stats")
    public ApiResponse<JsonNode> questionStats() {
        UserContext.requirePermission(AdminPermission.QUESTIONS_READ);
        return questionAdminClient.stats();
    }

    @GetMapping("/users")
    public ApiResponse<PageView<ProfileView>> users(@RequestParam(defaultValue = "") String keyword,
                                                    @RequestParam(defaultValue = "0") int page,
                                                    @RequestParam(defaultValue = "20") int size) {
        UserContext.requirePermission(AdminPermission.USERS_READ);
        return userAdminClient.list(keyword, page, size);
    }

    @GetMapping("/users/{id}")
    public ApiResponse<ProfileView> user(@PathVariable String id) {
        UserContext.requirePermission(AdminPermission.USERS_READ);
        return userAdminClient.profile(id);
    }

    @PatchMapping("/users/{id}")
    public ApiResponse<ProfileView> updateUser(@PathVariable String id,
                                               @RequestBody AdminUpdateRequest request) {
        UserContext.requirePermission(AdminPermission.USERS_WRITE);
        if (request.active() != null) {
            return adminAccess.changeAccountStatus(UserContext.requireUserId(), id, request.active(),
                    () -> userAdminClient.update(id, request));
        }
        return userAdminClient.update(id, request);
    }

    @GetMapping("/users/{id}/usage-logs")
    public ApiResponse<List<UsageLogView>> usageLogs(@PathVariable String id,
                                                     @RequestParam(defaultValue = "50") int limit) {
        UserContext.requirePermission(AdminPermission.USERS_READ);
        return userAdminClient.usageLogs(id, limit);
    }

    @GetMapping("/scenarios")
    public ApiResponse<List<ScenarioView>> scenarios() {
        UserContext.requirePermission(AdminPermission.SCENARIOS_READ);
        return interviewAdminClient.scenarios();
    }

    @PostMapping("/scenarios")
    public ApiResponse<ScenarioView> createScenario(@Valid @RequestBody ScenarioCommand command) {
        UserContext.requirePermission(AdminPermission.SCENARIOS_WRITE);
        return interviewAdminClient.createScenario(command);
    }

    @PutMapping("/scenarios/{id}")
    public ApiResponse<ScenarioView> updateScenario(@PathVariable String id,
                                                    @Valid @RequestBody ScenarioCommand command) {
        UserContext.requirePermission(AdminPermission.SCENARIOS_WRITE);
        return interviewAdminClient.updateScenario(id, command);
    }

    @DeleteMapping("/scenarios/{id}")
    public ApiResponse<Map<String, Object>> deleteScenario(@PathVariable String id) {
        UserContext.requirePermission(AdminPermission.SCENARIOS_WRITE);
        return interviewAdminClient.deleteScenario(id);
    }

    @GetMapping("/plans")
    public ApiResponse<List<AdminPlanView>> plans() {
        UserContext.requirePermission(AdminPermission.PLANS_READ);
        return paymentAdminClient.plans();
    }

    @PutMapping("/plans/{code}")
    public ApiResponse<AdminPlanView> savePlan(@PathVariable String code,
                                               @Valid @RequestBody AdminPlanCommand command) {
        UserContext.requirePermission(AdminPermission.PLANS_WRITE);
        return paymentAdminClient.savePlan(code, command);
    }

    @PatchMapping("/plans/{code}")
    public ApiResponse<AdminPlanView> togglePlan(@PathVariable String code,
                                                 @RequestBody PlanToggleRequest request) {
        UserContext.requirePermission(AdminPermission.PLANS_WRITE);
        return paymentAdminClient.togglePlan(code, request);
    }

    @GetMapping("/reports/{interviewId}")
    public ApiResponse<JsonNode> report(@PathVariable String interviewId) {
        UserContext.requirePermission(AdminPermission.REPORTS_READ);
        try {
            return reportAdminClient.get(interviewId);
        } catch (Exception e) {
            // 报表服务为可选依赖，失败时静默返回空数据。
            return ApiResponse.ok(null);
        }
    }

    @GetMapping("/config")
    public ApiResponse<Map<String, Object>> config() {
        UserContext.requirePermission(AdminPermission.CONFIG_READ);
        Map<String, Object> result = new LinkedHashMap<>(configService.all());
        if (!UserContext.get().isAdmin()) result.keySet().retainAll(DELEGATED_CONFIG);
        return ApiResponse.ok(result);
    }

    @PutMapping("/config/{key}")
    public ApiResponse<Map<String, Object>> updateConfig(@PathVariable String key,
                                                         @RequestBody ConfigValueRequest request) {
        UserContext.requirePermission(AdminPermission.CONFIG_WRITE);
        if (!UserContext.get().isAdmin() && !DELEGATED_CONFIG.contains(key)) {
            throw com.aiinterview.v2.common.error.BusinessException.forbidden("此系统配置仅限超级管理员维护");
        }
        configService.upsert(key, request.value());
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("key", key);
        result.put("value", request.value() == null ? "" : request.value());
        return ApiResponse.ok(result);
    }
}
