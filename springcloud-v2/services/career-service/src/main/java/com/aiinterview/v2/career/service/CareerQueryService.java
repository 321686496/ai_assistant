package com.aiinterview.v2.career.service;

import com.aiinterview.v2.career.entity.Application;
import com.aiinterview.v2.career.entity.ApplicationStatus;
import com.aiinterview.v2.career.entity.Company;
import com.aiinterview.v2.career.entity.InterviewRound;
import com.aiinterview.v2.career.entity.Offer;
import com.aiinterview.v2.career.entity.Position;
import com.aiinterview.v2.career.entity.Resume;
import com.aiinterview.v2.career.entity.RoundStatus;
import com.aiinterview.v2.career.repository.ApplicationRepository;
import com.aiinterview.v2.career.repository.CompanyRepository;
import com.aiinterview.v2.career.repository.InterviewRoundRepository;
import com.aiinterview.v2.career.repository.OfferRepository;
import com.aiinterview.v2.career.repository.PositionRepository;
import com.aiinterview.v2.career.repository.ResumeRepository;
import com.aiinterview.v2.common.error.BusinessException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 内部只读查询聚合：全局智能体工具与后台统计的唯一数据出口。
 * payload 结构与 common-feign 的 CareerInternalClient 记录类字段一一对应（键名即记录组件名），
 * 归属校验一律复用各 Service 的 requireOwned，越权与不存在统一 404。
 */
@Service
public class CareerQueryService {

    private final PositionService positionService;
    private final ResumeService resumeService;
    private final ApplicationService applicationService;
    private final ApplicationRepository applications;
    private final CompanyRepository companies;
    private final PositionRepository positions;
    private final ResumeRepository resumes;
    private final InterviewRoundRepository rounds;
    private final OfferRepository offers;
    private final ObjectMapper objectMapper;

    public CareerQueryService(PositionService positionService, ResumeService resumeService,
                              ApplicationService applicationService, ApplicationRepository applications,
                              CompanyRepository companies, PositionRepository positions,
                              ResumeRepository resumes, InterviewRoundRepository rounds,
                              OfferRepository offers, ObjectMapper objectMapper) {
        this.positionService = positionService;
        this.resumeService = resumeService;
        this.applicationService = applicationService;
        this.applications = applications;
        this.companies = companies;
        this.positions = positions;
        this.resumes = resumes;
        this.rounds = rounds;
        this.offers = offers;
        this.objectMapper = objectMapper;
    }

    /** 职位详情（含 AI 解析节点与所属公司名），供智能体工具 get_position。 */
    @Transactional(readOnly = true)
    public Map<String, Object> position(String userId, String positionId) {
        Position position = positionService.requireOwned(userId, positionId);
        // 公司按 userId 二次限定，避免越权带出他人公司名
        Company company = position.getCompanyId() == null ? null
                : companies.findByIdAndUserId(position.getCompanyId(), userId).orElse(null);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("id", position.getId());
        payload.put("userId", position.getUserId());
        payload.put("companyId", position.getCompanyId());
        payload.put("companyName", company == null ? null : company.getName());
        payload.put("title", position.getTitle());
        payload.put("jdText", position.getJdText());
        payload.put("analysis", parseOrNull(position.getAnalysisJson()));
        payload.put("status", position.getStatus().name());
        return payload;
    }

    /** 简历档案（含 AI profile 节点），供智能体工具 get_resume_profile。 */
    @Transactional(readOnly = true)
    public Map<String, Object> resumeProfile(String userId, String resumeId) {
        Resume resume = resumeService.requireOwned(userId, resumeId);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("id", resume.getId());
        payload.put("userId", resume.getUserId());
        payload.put("version", resume.getVersion());
        payload.put("filename", resume.getFilename());
        payload.put("status", resume.getStatus().name());
        payload.put("profile", parseOrNull(resume.getProfileJson()));
        return payload;
    }

    /** 申请关联简历档案（复用 resumeProfile 结构），供 Coach / generate_briefing 使用。 */
    @Transactional(readOnly = true)
    public Map<String, Object> applicationResumeProfile(String userId, String applicationId) {
        Application application = applicationService.requireOwned(userId, applicationId);
        if (application.getResumeId() == null || application.getResumeId().isBlank()) {
            throw BusinessException.notFound("RESUME_NOT_FOUND", "申请未关联简历");
        }
        return resumeProfile(userId, application.getResumeId());
    }

    /** 公司信息（按 userId 归属校验），供 generate_briefing 组装公司上下文。 */
    @Transactional(readOnly = true)
    public Map<String, Object> company(String userId, String companyId) {
        Company company = companies.findByIdAndUserId(companyId, userId)
                .orElseThrow(() -> BusinessException.notFound("COMPANY_NOT_FOUND", "公司不存在"));
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("id", company.getId());
        payload.put("name", company.getName());
        payload.put("industry", company.getIndustry());
        payload.put("size", company.getSize());
        payload.put("website", company.getWebsite());
        return payload;
    }

    /**
     * 申请进度聚合：申请 + 所属职位 + 轮次（scheduledAt 升序）+ Offer（receivedAt 倒序），
     * 供智能体工具 get_application_status 回答"申请进展到哪一步"。
     */
    @Transactional(readOnly = true)
    public Map<String, Object> applicationStatus(String userId, String applicationId) {
        Application application = applicationService.requireOwned(userId, applicationId);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("id", application.getId());
        payload.put("status", application.getStatus().name());
        payload.put("expectedSalary", application.getExpectedSalary());
        payload.put("appliedAt", application.getAppliedAt());
        // 申请创建时已校验职位归属，职位被硬删等异常数据按 404 处理（不返回残缺 payload）
        payload.put("position", position(userId, application.getPositionId()));
        payload.put("rounds", rounds.findByApplicationIdAndDeletedFalseOrderByScheduledAtAsc(applicationId)
                .stream().map(this::roundPayload).toList());
        payload.put("offers", offers.findByApplicationIdAndDeletedFalseOrderByReceivedAtDesc(applicationId)
                .stream().map(this::offerPayload).toList());
        return payload;
    }

    /** 管道统计：状态分布 + 各实体总量，admin 后台消费（全局口径，不区分用户）。 */
    @Transactional(readOnly = true)
    public Map<String, Object> stats() {
        Map<String, Object> counts = new LinkedHashMap<>();
        for (ApplicationStatus status : ApplicationStatus.values()) {
            counts.put(status.name(), applications.countByStatusAndDeletedFalse(status));
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("applicationStatusCounts", counts);
        payload.put("totalApplications", applications.countByDeletedFalse());
        payload.put("totalPositions", positions.count());
        payload.put("totalResumes", resumes.count());
        payload.put("totalRounds", rounds.countByDeletedFalse());
        payload.put("totalOffers", offers.countByDeletedFalse());
        return payload;
    }

    /** 全部申请摘要（计划④智能体工具 get_application_status 不传 applicationId 时消费）：按 updatedAt 倒序。 */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> applicationSummaries(String userId) {
        return applications.findByUserIdAndDeletedFalseOrderByUpdatedAtDesc(userId).stream()
                .map(this::summaryPayload)
                .toList();
    }

    /**
     * 单条摘要：公司/职位名宽容取用（关联缺失为 null），nextRound 取最早（scheduledAt 升序）的 PLANNED 轮次。
     * 键名与顺序即 CareerApplicationSummaryPayload 记录组件合同，不得漂移。
     */
    private Map<String, Object> summaryPayload(Application application) {
        // 申请已按 userId 过滤，且创建时校验过公司/职位归属，此处按主键取用不会带出他人数据
        Company company = application.getCompanyId() == null ? null
                : companies.findById(application.getCompanyId()).orElse(null);
        Position position = application.getPositionId() == null ? null
                : positions.findById(application.getPositionId()).orElse(null);
        List<InterviewRound> roundList = rounds
                .findByApplicationIdAndDeletedFalseOrderByScheduledAtAsc(application.getId());
        InterviewRound nextRound = roundList.stream()
                .filter(round -> round.getStatus() == RoundStatus.PLANNED)
                .findFirst()
                .orElse(null);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("id", application.getId());
        payload.put("status", application.getStatus().name());
        payload.put("companyName", company == null ? null : company.getName());
        payload.put("positionTitle", position == null ? null : position.getTitle());
        payload.put("updatedAt", application.getUpdatedAt());
        payload.put("roundCount", roundList.size());
        payload.put("nextRoundType", nextRound == null ? null : nextRound.getRoundType());
        payload.put("nextRoundScheduledAt", nextRound == null ? null : nextRound.getScheduledAt());
        return payload;
    }

    private Map<String, Object> roundPayload(InterviewRound round) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("id", round.getId());
        payload.put("roundType", round.getRoundType());
        payload.put("status", round.getStatus().name());
        payload.put("scheduledAt", round.getScheduledAt());
        payload.put("locationOrLink", round.getLocationOrLink());
        payload.put("briefing", parseOrNull(round.getBriefingJson()));
        return payload;
    }

    private Map<String, Object> offerPayload(Offer offer) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("id", offer.getId());
        payload.put("status", offer.getStatus().name());
        payload.put("baseSalary", offer.getBaseSalary());
        payload.put("bonus", offer.getBonus());
        payload.put("equity", offer.getEquity());
        payload.put("location", offer.getLocation());
        payload.put("receivedAt", offer.getReceivedAt());
        payload.put("deadlineAt", offer.getDeadlineAt());
        return payload;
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
