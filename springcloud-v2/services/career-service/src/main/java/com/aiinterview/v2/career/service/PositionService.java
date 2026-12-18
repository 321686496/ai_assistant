package com.aiinterview.v2.career.service;

import com.aiinterview.v2.career.dto.CompanyDtos.PositionView;
import com.aiinterview.v2.career.dto.PositionDtos.PositionCommand;
import com.aiinterview.v2.career.dto.PositionDtos.PositionUpdateCommand;
import com.aiinterview.v2.career.entity.Position;
import com.aiinterview.v2.career.entity.PositionStatus;
import com.aiinterview.v2.career.repository.ApplicationRepository;
import com.aiinterview.v2.career.repository.CompanyRepository;
import com.aiinterview.v2.career.repository.PositionRepository;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.common.feign.client.AiCareerClient;
import com.aiinterview.v2.common.feign.client.AiCareerClient.JdAnalysisCommand;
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
 * 职位：可独立存在或挂靠公司；AI 解析可空，用户覆盖后不触发重解析。
 */
@Service
public class PositionService {

    private static final Logger log = LoggerFactory.getLogger(PositionService.class);
    /** AI 侧未给出说明时的兜底话术。 */
    private static final String AI_UNAVAILABLE = "AI 服务暂不可用，可稍后重试";

    private final PositionRepository positions;
    private final CompanyRepository companies;
    private final ApplicationRepository applications;
    private final CareerAiGateway aiGateway;
    private final AiCareerClient aiCareerClient;
    private final ObjectMapper objectMapper;

    public PositionService(PositionRepository positions, CompanyRepository companies,
                           ApplicationRepository applications, CareerAiGateway aiGateway,
                           AiCareerClient aiCareerClient, ObjectMapper objectMapper) {
        this.positions = positions;
        this.companies = companies;
        this.applications = applications;
        this.aiGateway = aiGateway;
        this.aiCareerClient = aiCareerClient;
        this.objectMapper = objectMapper;
    }

    @Transactional(readOnly = true)
    public List<PositionView> list(String userId) {
        return positions.findByUserIdOrderByCreatedAtDesc(userId).stream().map(this::toView).toList();
    }

    @Transactional(readOnly = true)
    public PositionView get(String userId, String positionId) {
        return toView(requireOwned(userId, positionId));
    }

    @Transactional
    public PositionView create(String userId, PositionCommand command) {
        if (command.companyId() != null && !command.companyId().isBlank()) {
            companies.findByIdAndUserId(command.companyId(), userId)
                    .orElseThrow(() -> BusinessException.notFound("COMPANY_NOT_FOUND", "公司不存在"));
        }
        Position position = Position.create(UUID.randomUUID().toString(), userId, command.companyId(),
                command.title(), command.jdText(), command.sourceUrl());
        return toView(positions.save(position));
    }

    @Transactional
    public PositionView update(String userId, String positionId, PositionUpdateCommand command) {
        Position position = requireOwned(userId, positionId);
        if (command.status() != null && !command.status().isBlank()) {
            position.changeStatus(parseStatus(command.status()));
        }
        position.update(command.title(), command.jdText(), command.sourceUrl(), command.companyId());
        return toView(position);
    }

    @Transactional
    public void delete(String userId, String positionId) {
        Position position = requireOwned(userId, positionId);
        if (applications.existsByPositionIdAndDeletedFalse(positionId)) {
            throw BusinessException.conflict("POSITION_IN_USE", "职位存在关联的申请，无法删除");
        }
        positions.delete(position);
    }

    /** AI 解析落库：Task 11/12 的 AI 端点与 Task 14 内部接口复用。 */
    @Transactional
    public void attachAnalysis(String positionId, String userId, JsonNode analysis) {
        Position position = requireOwned(userId, positionId);
        try {
            position.attachAnalysis(objectMapper.writeValueAsString(analysis));
        } catch (Exception e) {
            throw BusinessException.badRequest("ANALYSIS_INVALID", "AI 解析结果不是合法 JSON");
        }
    }

    /**
     * JD 分析（计划一 Task 11 定义，原实现遗漏，计划五职位页消费）：
     * 归属校验取 JD 原文 → ai-service jd-analysis → 成功落库 analysisJson。
     * 配额 key 传 null（计划一第 5 节配额矩阵：JD 分析第一版不扣减，仅 requestId 幂等）；
     * 简历档案传 null（职位页无简历上下文）；AI 失败返回 generated=false 不抛 5xx，可重试。
     */
    @Transactional
    public Map<String, Object> analyze(String userId, String positionId, String requestId) {
        Position position = requireOwned(userId, positionId);
        CareerAiGateway.AiCallResult result = aiGateway.call(userId, null, "jd-analysis", positionId,
                requestId, "JD 分析",
                () -> unwrap(aiCareerClient.analyzeJd(
                        new JdAnalysisCommand(userId, positionId, position.getJdText(), null))));
        if (result.generated() && result.payload() != null && !result.payload().isNull()) {
            try {
                position.attachAnalysis(objectMapper.writeValueAsString(result.payload()));
                positions.save(position);
            } catch (Exception e) {
                log.warn("JD 分析落库失败 positionId={}: {}", positionId, e.getMessage());
                return Map.of("generated", false, "analysis", null,
                        "error", "JD 分析结果保存失败：" + e.getMessage());
            }
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("generated", result.generated());
        body.put("analysis", result.generated() ? result.payload() : null);
        body.put("error", result.error() == null ? (result.generated() ? null : AI_UNAVAILABLE) : result.error());
        return body;
    }

    /** Task 11/13 的 AI 输入与 Task 14 内部接口复用：取出 JD 分析节点（未解析时为 null）。 */
    @Transactional(readOnly = true)
    public JsonNode analysisNode(String userId, String positionId) {
        if (positionId == null || positionId.isBlank()) {
            return null;
        }
        return parseOrNull(requireOwned(userId, positionId).getAnalysisJson());
    }

    @Transactional(readOnly = true)
    public Position requireOwned(String userId, String positionId) {
        return positions.findByIdAndUserId(positionId, userId)
                .orElseThrow(() -> BusinessException.notFound("POSITION_NOT_FOUND", "职位不存在"));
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

    private PositionStatus parseStatus(String status) {
        try {
            return PositionStatus.valueOf(status.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw BusinessException.badRequest("INVALID_STATUS", "非法的职位状态：" + status);
        }
    }

    private PositionView toView(Position position) {
        JsonNode analysis = parseOrNull(position.getAnalysisJson());
        return new PositionView(position.getId(), position.getCompanyId(), position.getTitle(),
                position.getJdText(), analysis, position.getSourceUrl(),
                position.getStatus().name(), position.getCreatedAt());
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
}
