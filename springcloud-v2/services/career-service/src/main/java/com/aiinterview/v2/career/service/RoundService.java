package com.aiinterview.v2.career.service;

import com.aiinterview.v2.career.dto.RoundDtos.RoundCommand;
import com.aiinterview.v2.career.dto.RoundDtos.RoundUpdateCommand;
import com.aiinterview.v2.career.dto.RoundDtos.RoundView;
import com.aiinterview.v2.career.entity.Application;
import com.aiinterview.v2.career.entity.InterviewRound;
import com.aiinterview.v2.career.entity.RoundStatus;
import com.aiinterview.v2.career.repository.InterviewRoundRepository;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.common.feign.client.AiCareerClient;
import com.aiinterview.v2.common.feign.client.AiCareerClient.BriefingCommand;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 轮次日程与 AI 前情提纲（briefing 不扣配额，仅 requestId 幂等）。
 * 越权与不存在统一 404 ROUND_NOT_FOUND；非法流转 409 ILLEGAL_TRANSITION；
 * AI 失败返回 generated=false 不抛 5xx，briefingJson 保持空可重试。
 */
@Service
public class RoundService {

    private static final Logger log = LoggerFactory.getLogger(RoundService.class);
    /** AI 侧未给出说明时的兜底话术。 */
    private static final String AI_UNAVAILABLE = "AI 服务暂不可用，可稍后重试";

    private final InterviewRoundRepository rounds;
    private final ApplicationService applicationService;
    private final PositionService positionService;
    private final ResumeService resumeService;
    private final CompanyService companyService;
    private final CareerAiGateway aiGateway;
    private final AiCareerClient aiCareerClient;
    private final ObjectMapper objectMapper;

    public RoundService(InterviewRoundRepository rounds, ApplicationService applicationService,
                        PositionService positionService, ResumeService resumeService,
                        CompanyService companyService, CareerAiGateway aiGateway,
                        AiCareerClient aiCareerClient, ObjectMapper objectMapper) {
        this.rounds = rounds;
        this.applicationService = applicationService;
        this.positionService = positionService;
        this.resumeService = resumeService;
        this.companyService = companyService;
        this.aiGateway = aiGateway;
        this.aiCareerClient = aiCareerClient;
        this.objectMapper = objectMapper;
    }

    /** 轮次列表：按排期升序（未排期的沉底由数据库 NULLS LAST 语义保证）。 */
    @Transactional(readOnly = true)
    public List<RoundView> list(String userId, String applicationId) {
        applicationService.requireOwned(userId, applicationId);
        return rounds.findByApplicationIdAndDeletedFalseOrderByScheduledAtAsc(applicationId).stream()
                .map(round -> RoundView.of(round, parseOrNull(round.getBriefingJson()))).toList();
    }

    @Transactional(readOnly = true)
    public RoundView get(String userId, String applicationId, String roundId) {
        applicationService.requireOwned(userId, applicationId);
        InterviewRound round = requireOwned(applicationId, roundId);
        return RoundView.of(round, parseOrNull(round.getBriefingJson()));
    }

    @Transactional
    public RoundView create(String userId, String applicationId, RoundCommand command) {
        applicationService.requireOwned(userId, applicationId);
        InterviewRound round = InterviewRound.create(UUID.randomUUID().toString(), applicationId,
                command.roundType(), command.scheduledAt(), command.locationOrLink(), command.notes());
        return RoundView.of(rounds.save(round), null);
    }

    /**
     * 局部更新：状态流转走 RoundStatus 状态机（相同状态 no-op，非法流转 409）；
     * 其余字段 null 表示不修改。
     */
    @Transactional
    public RoundView update(String userId, String applicationId, String roundId, RoundUpdateCommand command) {
        applicationService.requireOwned(userId, applicationId);
        InterviewRound round = requireOwned(applicationId, roundId);
        if (command.status() != null && !command.status().isBlank()) {
            RoundStatus target;
            try {
                target = RoundStatus.valueOf(command.status().trim().toUpperCase());
            } catch (IllegalArgumentException e) {
                throw BusinessException.badRequest("INVALID_STATUS", "非法的轮次状态：" + command.status());
            }
            if (target != round.getStatus()) {
                if (!round.getStatus().canTransitionTo(target)) {
                    throw BusinessException.conflict("ILLEGAL_TRANSITION",
                            "轮次当前状态为 " + round.getStatus() + "，不允许流转到 " + target);
                }
                round.changeStatus(target);
            }
        }
        round.update(command.roundType(), command.scheduledAt(), command.locationOrLink(), command.notes());
        return RoundView.of(rounds.save(round), parseOrNull(round.getBriefingJson()));
    }

    @Transactional
    public void delete(String userId, String applicationId, String roundId) {
        applicationService.requireOwned(userId, applicationId);
        InterviewRound round = requireOwned(applicationId, roundId);
        round.softDelete();
        rounds.save(round);
    }

    /**
     * 生成前情提纲：JD 分析 + 简历档案 + 前几轮复盘摘要 + 公司信息喂给 RoundBriefingAgent。
     * AI 失败返回 generated=false 且不落库，briefingJson 保持空（可凭 requestId 重试）。
     */
    @Transactional
    public Map<String, Object> briefing(String userId, String applicationId, String roundId, String requestId) {
        InterviewRound round = requireOwned(applicationId, roundId);
        if (round.getStatus() == RoundStatus.CANCELLED) {
            throw BusinessException.conflict("ILLEGAL_TRANSITION", "轮次已取消，无法生成提纲");
        }
        Application application = applicationService.requireOwned(userId, applicationId);
        JsonNode positionAnalysis = positionService.analysisNode(userId, application.getPositionId());
        JsonNode resumeProfile = application.getResumeId() == null
                ? null : resumeService.profileNode(userId, application.getResumeId());
        JsonNode companyInfo = companyService.infoNode(userId, application.getCompanyId());

        // previousSummaries 为前几轮"复盘摘要"，InterviewRound 暂无该字段（计划②/后续补充），第一版传空数组
        CareerAiGateway.AiCallResult result = aiGateway.call(userId, null, "round-briefing", roundId,
                requestId, "轮次前情提纲",
                () -> unwrap(aiCareerClient.roundBriefing(new BriefingCommand(userId, roundId,
                        positionAnalysis, resumeProfile, List.of(), companyInfo))));

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("generated", result.generated());
        if (result.generated() && result.payload() != null && !result.payload().isNull()) {
            try {
                round.attachBriefing(objectMapper.writeValueAsString(result.payload()));
                rounds.save(round);
                body.put("briefing", result.payload());
            } catch (Exception e) {
                log.warn("轮次提纲序列化失败 roundId={}: {}", roundId, e.getMessage());
                body.put("generated", false);
                body.put("error", "提纲序列化失败：" + e.getMessage());
            }
        } else {
            body.put("briefing", null);
            body.put("error", result.error() == null ? AI_UNAVAILABLE : result.error());
        }
        return body;
    }

    /**
     * 内部写回前情提纲（智能体 generate_briefing 生成后落库）：
     * userId 显式归属校验，轮次取消不可写回，空提纲 400。
     */
    @Transactional
    public Map<String, Object> attachBriefing(String userId, String applicationId, String roundId, JsonNode briefing) {
        if (applicationId == null || applicationId.isBlank()) {
            throw BusinessException.badRequest("EMPTY_APPLICATION_ID", "applicationId 不能为空");
        }
        if (briefing == null || briefing.isNull()) {
            throw BusinessException.badRequest("EMPTY_BRIEFING", "提纲内容不能为空");
        }
        applicationService.requireOwned(userId, applicationId);
        InterviewRound round = requireOwned(applicationId, roundId);
        if (round.getStatus() == RoundStatus.CANCELLED) {
            throw BusinessException.conflict("ILLEGAL_TRANSITION", "轮次已取消，无法写回提纲");
        }
        try {
            round.attachBriefing(objectMapper.writeValueAsString(briefing));
        } catch (Exception e) {
            throw BusinessException.badRequest("BRIEFING_SERIALIZE_FAILED", "提纲序列化失败：" + e.getMessage());
        }
        rounds.save(round);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("roundId", round.getId());
        body.put("briefing", briefing);
        return body;
    }

    /** Feign 响应拆包：success=false 时按 AI 失败处理（网关会降级为 generated=false）。 */
    private JsonNode unwrap(ApiResponse<JsonNode> response) {
        if (response == null || !response.success()) {
            String message = response == null || response.error() == null
                    ? AI_UNAVAILABLE : response.error().message();
            throw BusinessException.badRequest("AI_FAILED", message);
        }
        return response.data();
    }

    private JsonNode parseOrNull(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readTree(json);
        } catch (Exception e) {
            return null;
        }
    }

    private InterviewRound requireOwned(String applicationId, String roundId) {
        return rounds.findByIdAndApplicationIdAndDeletedFalse(roundId, applicationId)
                .orElseThrow(() -> BusinessException.notFound("ROUND_NOT_FOUND", "轮次不存在"));
    }
}
