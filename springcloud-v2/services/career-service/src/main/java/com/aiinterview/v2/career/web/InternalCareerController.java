package com.aiinterview.v2.career.web;

import com.aiinterview.v2.career.service.CareerQueryService;
import com.aiinterview.v2.career.service.RoundService;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.common.feign.client.CareerInternalClient.CareerRoundBriefingCommand;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 仅供服务间调用（全局智能体工具、admin 统计），由 InternalAuthFilter 保护 /internal/**，
 * 故不走 UserContext，数据归属由必传的 userId 参数显式指定。
 * 路由、参数名与返回结构是跨服务合同，必须与 common-feign 的 CareerInternalClient 逐一对应。
 */
@RestController
@RequestMapping("/internal/career")
public class InternalCareerController {

    private final CareerQueryService queryService;
    private final RoundService roundService;

    public InternalCareerController(CareerQueryService queryService, RoundService roundService) {
        this.queryService = queryService;
        this.roundService = roundService;
    }

    /** CareerInternalClient#position：职位 + AI 解析结果（get_position 工具）。 */
    @GetMapping("/positions/{positionId}")
    public ApiResponse<Map<String, Object>> position(@PathVariable("positionId") String positionId,
                                                     @RequestParam(value = "userId", required = false) String userId) {
        return ApiResponse.ok(queryService.position(requireUserId(userId), positionId));
    }

    /** CareerInternalClient#resumeProfile：简历元信息 + AI 档案（get_resume_profile 工具）。 */
    @GetMapping("/resumes/{resumeId}/profile")
    public ApiResponse<Map<String, Object>> resumeProfile(@PathVariable("resumeId") String resumeId,
                                                          @RequestParam(value = "userId", required = false) String userId) {
        return ApiResponse.ok(queryService.resumeProfile(requireUserId(userId), resumeId));
    }

    /** CareerInternalClient#applicationStatus：申请 + 职位 + 轮次 + Offer 聚合（get_application_status 工具）。 */
    @GetMapping("/applications/{applicationId}/status")
    public ApiResponse<Map<String, Object>> applicationStatus(@PathVariable("applicationId") String applicationId,
                                                              @RequestParam(value = "userId", required = false) String userId) {
        return ApiResponse.ok(queryService.applicationStatus(requireUserId(userId), applicationId));
    }

    /** CareerInternalClient#stats：管道统计，全局口径无需 userId（admin 消费）。 */
    @GetMapping("/stats")
    public ApiResponse<Map<String, Object>> stats() {
        return ApiResponse.ok(queryService.stats());
    }

    /**
     * CareerInternalClient#applicationSummaries：全部申请摘要（get_application_status 工具的无 id 分支）。
     * userId 显式命名以对齐 Feign 契约（对照用例按 RequestParam#value 比对参数名）。
     */
    @GetMapping("/application-summaries")
    public ApiResponse<List<Map<String, Object>>> applicationSummaries(
            @RequestParam(value = "userId", required = false) String userId) {
        return ApiResponse.ok(queryService.applicationSummaries(requireUserId(userId)));
    }

    /** CareerInternalClient#applicationResumeProfile：申请关联的简历档案（复用 resumeProfile 结构）。 */
    @GetMapping("/applications/{applicationId}/resume-profile")
    public ApiResponse<Map<String, Object>> applicationResumeProfile(
            @PathVariable("applicationId") String applicationId,
            @RequestParam(value = "userId", required = false) String userId) {
        return ApiResponse.ok(queryService.applicationResumeProfile(requireUserId(userId), applicationId));
    }

    /** CareerInternalClient#company：公司信息（userId 归属校验）。 */
    @GetMapping("/companies/{companyId}")
    public ApiResponse<Map<String, Object>> company(@PathVariable("companyId") String companyId,
                                                    @RequestParam(value = "userId", required = false) String userId) {
        return ApiResponse.ok(queryService.company(requireUserId(userId), companyId));
    }

    /** CareerInternalClient#attachBriefing：内部写回轮次前情提纲（generate_briefing 工具）。 */
    @PostMapping("/rounds/{roundId}/briefing")
    public ApiResponse<Map<String, Object>> attachBriefing(@PathVariable("roundId") String roundId,
                                                           @RequestBody CareerRoundBriefingCommand command) {
        if (command == null) {
            throw BusinessException.badRequest("EMPTY_COMMAND", "请求体不能为空");
        }
        String userId = requireUserId(command.userId());
        JsonNode briefing = command.briefing();
        return ApiResponse.ok(roundService.attachBriefing(userId, command.applicationId(), roundId, briefing));
    }

    /**
     * userId 显式校验：required=false + 手工判空，是为了给出 400 USER_REQUIRED
     * ——MissingServletRequestParameterException 未被全局异常处理覆盖，会退化成 500。
     */
    private static String requireUserId(String userId) {
        if (userId == null || userId.isBlank()) {
            throw BusinessException.badRequest("USER_REQUIRED", "内部调用必须指定数据归属用户 userId");
        }
        return userId;
    }
}
