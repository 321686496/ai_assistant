package com.aiinterview.v2.interview.web;

import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.interview.dto.InterviewDetailView;
import com.aiinterview.v2.interview.dto.InterviewView;
import com.aiinterview.v2.interview.dto.MockInterviewCommand;
import com.aiinterview.v2.interview.dto.ScenarioAdminView;
import com.aiinterview.v2.interview.dto.ScenarioCommand;
import com.aiinterview.v2.interview.repository.InterviewRepository;
import com.aiinterview.v2.interview.service.InterviewService;
import com.aiinterview.v2.interview.service.ScenarioService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 仅供服务间调用（报告服务、管理后台），由内部令牌保护。
 */
@RestController
@RequestMapping("/internal")
public class InternalInterviewController {

    private final InterviewService interviewService;
    private final ScenarioService scenarioService;
    private final InterviewRepository interviewRepository;

    public InternalInterviewController(InterviewService interviewService, ScenarioService scenarioService,
                                       InterviewRepository interviewRepository) {
        this.interviewService = interviewService;
        this.scenarioService = scenarioService;
        this.interviewRepository = interviewRepository;
    }

    @GetMapping("/interviews/stats")
    public ApiResponse<Map<String, Object>> stats() {
        long total = interviewRepository.count();
        long finished = interviewRepository.countByStatus("FINISHED");
        long active = interviewRepository.countByStatus("LIVE");
        long minutes = Math.round(interviewRepository.sumDurationSec() / 60.0);
        return ApiResponse.ok(Map.of(
                "totalInterviews", total,
                "finishedInterviews", finished,
                "activeInterviews", active,
                "totalMinutes", minutes));
    }

    @GetMapping("/interviews/stats/daily")
    public ApiResponse<Map<String, Long>> daily(@RequestParam Instant start, @RequestParam Instant end) {
        Map<String, Long> result = new LinkedHashMap<>();
        interviewRepository.dailyStarts(start, end).forEach(row -> result.put((String) row[0], ((Number) row[1]).longValue()));
        return ApiResponse.ok(result);
    }

    @GetMapping("/interviews/by-application/{applicationId}")
    public ApiResponse<List<InterviewView>> byApplication(@PathVariable String applicationId) {
        return ApiResponse.ok(interviewService.listByApplication(applicationId));
    }

    /**
     * 申请删除时解除面试关联（面试记录保留，仅置空 applicationId/roundId）。
     */
    @PostMapping("/interviews/detach-application")
    public ApiResponse<Map<String, Object>> detachApplication(@Valid @RequestBody DetachCommand command) {
        int detached = interviewService.detachApplication(command.applicationId());
        return ApiResponse.ok(Map.of("detached", detached));
    }

    public record DetachCommand(@NotBlank String applicationId) {
    }

    @GetMapping("/interviews/{interviewId}")
    public ApiResponse<InterviewDetailView> detail(@PathVariable String interviewId) {
        return ApiResponse.ok(interviewService.detailInternal(interviewId));
    }

    /** 智能体确认动作创建模拟面试：场景校验在本层做，创建与额度预检委托 InterviewService。 */
    @PostMapping("/interviews/mock-create")
    public ApiResponse<Map<String, Object>> mockCreate(@RequestBody MockInterviewCommand command) {
        String scenarioId = command.scenarioId() == null ? "" : command.scenarioId().trim();
        if (!scenarioId.isBlank()) {
            try {
                scenarioService.activeQuestions(scenarioId);
            } catch (Exception e) {
                throw BusinessException.badRequest("SCENARIO_NOT_ACTIVE", "面试场景不存在或未启用");
            }
        }
        return ApiResponse.ok(interviewService.mockCreate(command));
    }

    @GetMapping("/scenarios")
    public ApiResponse<List<ScenarioAdminView>> scenarios() {
        return ApiResponse.ok(scenarioService.adminList());
    }

    @GetMapping("/scenarios/{id}")
    public ApiResponse<ScenarioAdminView> scenario(@PathVariable String id) {
        return ApiResponse.ok(scenarioService.adminGet(id));
    }

    @PostMapping("/scenarios")
    public ApiResponse<ScenarioAdminView> createScenario(@Valid @RequestBody ScenarioCommand command) {
        return ApiResponse.ok(scenarioService.create(command));
    }

    @PatchMapping("/scenarios/{id}")
    public ApiResponse<ScenarioAdminView> updateScenario(@PathVariable String id,
                                                         @Valid @RequestBody ScenarioCommand command) {
        return ApiResponse.ok(scenarioService.update(id, command));
    }

    @DeleteMapping("/scenarios/{id}")
    public ApiResponse<Map<String, Object>> deleteScenario(@PathVariable String id) {
        scenarioService.delete(id);
        return ApiResponse.ok(Map.of("ok", true));
    }
}
