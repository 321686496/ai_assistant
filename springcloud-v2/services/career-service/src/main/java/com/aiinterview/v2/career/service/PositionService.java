package com.aiinterview.v2.career.service;

import com.aiinterview.v2.career.dto.CompanyDtos.PositionView;
import com.aiinterview.v2.career.dto.PositionDtos.PositionCommand;
import com.aiinterview.v2.career.dto.PositionDtos.PositionUpdateCommand;
import com.aiinterview.v2.career.entity.Position;
import com.aiinterview.v2.career.entity.PositionStatus;
import com.aiinterview.v2.career.repository.ApplicationRepository;
import com.aiinterview.v2.career.repository.CompanyRepository;
import com.aiinterview.v2.career.repository.PositionRepository;
import com.aiinterview.v2.common.error.BusinessException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

/**
 * 职位：可独立存在或挂靠公司；AI 解析可空，用户覆盖后不触发重解析。
 */
@Service
public class PositionService {

    private final PositionRepository positions;
    private final CompanyRepository companies;
    private final ApplicationRepository applications;
    private final ObjectMapper objectMapper;

    public PositionService(PositionRepository positions, CompanyRepository companies,
                           ApplicationRepository applications, ObjectMapper objectMapper) {
        this.positions = positions;
        this.companies = companies;
        this.applications = applications;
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
