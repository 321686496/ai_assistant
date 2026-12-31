package com.aiinterview.v2.career.service;

import com.aiinterview.v2.career.entity.Resume;
import com.aiinterview.v2.career.repository.ResumeRepository;
import com.aiinterview.v2.career.storage.MinioFileStorage;
import com.aiinterview.v2.common.api.ApiError;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.common.feign.client.AiCareerClient;
import com.aiinterview.v2.common.feign.client.AiCareerClient.ResumeParseCommand;
import com.aiinterview.v2.common.feign.client.KnowledgeExtractClient;
import com.aiinterview.v2.common.feign.client.UserAiQuotaClient;
import com.aiinterview.v2.common.quota.QuotaKeys;
import com.fasterxml.jackson.databind.ObjectMapper;
import feign.FeignException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Base64;

/**
 * 简历异步解析（对齐 knowledge-service 文档状态机）：
 * 文本抽取失败 → FAILED（可重新上传新版本）；AI 失败 → READY + error（可 analyze 重试）。
 * parse() 为同步入口（测试与上传落库前的流转直接复用），parseAsync() 为上传后的异步入口。
 */
@Service
public class ResumeParseService {

    private static final Logger log = LoggerFactory.getLogger(ResumeParseService.class);

    private final ResumeRepository resumes;
    private final MinioFileStorage storage;
    private final KnowledgeExtractClient extractClient;
    private final AiCareerClient aiCareerClient;
    private final UserAiQuotaClient quotaClient;
    private final CareerAiGateway aiGateway;
    private final ObjectMapper objectMapper;

    public ResumeParseService(ResumeRepository resumes, MinioFileStorage storage,
                              KnowledgeExtractClient extractClient, AiCareerClient aiCareerClient,
                              UserAiQuotaClient quotaClient, CareerAiGateway aiGateway,
                              ObjectMapper objectMapper) {
        this.resumes = resumes;
        this.storage = storage;
        this.extractClient = extractClient;
        this.aiCareerClient = aiCareerClient;
        this.quotaClient = quotaClient;
        this.aiGateway = aiGateway;
        this.objectMapper = objectMapper;
    }

    /** 上传触发的异步入口；解析所需信息全部从库里取，异步线程不携带请求上下文。 */
    @Async("careerParseExecutor")
    public void parseAsync(String resumeId) {
        try {
            parse(resumeId);
        } catch (Exception e) {
            log.error("简历异步解析异常 resumeId={}", resumeId, e);
        }
    }

    /**
     * 同步解析：MinIO 下载 → knowledge 抽取 → rawText 落库 → AI 档案 → READY。
     * 抽取阶段任何失败（存储不可用、远程解析异常）都落 FAILED 并退款，状态机不会卡在 PROCESSING。
     * 不加 @Transactional：每次 save 独立提交，rawText 在 AI 档案生成期间即可被详情接口读到（实时查看），
     * 同时避免 AI 调用期间长时间占用数据库事务/连接。
     */
    public void parse(String resumeId) {
        Resume resume = resumes.findById(resumeId).orElse(null);
        if (resume == null) {
            return;
        }
        try {
            byte[] bytes = storage.download(resume.getFilePath());
            KnowledgeExtractClient.ExtractPayload payload = unwrap(extractClient.extract(
                    new KnowledgeExtractClient.ExtractCommand(resume.getFilename(),
                            Base64.getEncoder().encodeToString(bytes))));
            resume.attachRawText(payload.text());
            resumes.save(resume);
        } catch (Exception e) {
            String message = e instanceof BusinessException be ? be.getMessage() : "简历解析失败，请重试";
            log.warn("简历文本抽取失败 resumeId={}: {}", resumeId, e.getMessage());
            resume.failed(message);
            resumes.save(resume);
            refundQuietly(resume, "career:resume-parse:" + resume.getId());
            return;
        }
        runProfileAgent(resume, "career:resume-parse:" + resume.getId());
        resumes.save(resume);
    }

    /**
     * analyze 重试入口：仅已有原文可触发；重新扣 1 次 resumeParse 配额。
     * requestId 保证同一请求重试不会重复扣费（幂等键 user-service 侧去重）。
     * 不加 @Transactional：AI 生成可达 1~2 分钟，避免长时间占用数据库连接/事务；
     * resume 的读写分别由 repository 方法独立提交。
     */
    public CareerAiGateway.AiCallResult reanalyze(String userId, String resumeId, String requestId) {
        Resume resume = resumes.findByIdAndUserId(resumeId, userId)
                .orElseThrow(() -> BusinessException.notFound("RESUME_NOT_FOUND", "简历不存在"));
        if (resume.getRawText() == null || resume.getRawText().isBlank()) {
            throw BusinessException.conflict("RAW_TEXT_MISSING", "简历原文尚未抽取完成，无法生成档案");
        }
        String operationId = "career:resume-analyze:" + resumeId + ":"
                + CareerAiGateway.normalizeRequestId(requestId);
        debit(userId, operationId);
        CareerAiGateway.AiCallResult result = runProfileAgent(resume, operationId);
        resumes.save(resume);
        return result;
    }

    /** 上传路径的配额扣减入口（ResumeService.upload 在事务内调用）。 */
    @Transactional
    public void debitParseQuota(String userId, String operationId) {
        debit(userId, operationId);
    }

    /** 上传落盘失败时的退款入口（幂等键 = 扣减 operationId + ":refund"）。 */
    public void refundParseQuotaQuietly(String userId, String operationId) {
        try {
            quotaClient.refundQuietly(userId, new UserAiQuotaClient.AiDebitCommand(
                    operationId + ":refund", QuotaKeys.RESUME_PARSE, "上传失败退款"));
        } catch (Exception e) {
            log.warn("简历配额退款失败 userId={} operationId={}: {}", userId, operationId, e.getMessage());
        }
    }

    /**
     * 调用 ResumeParseAgent 并把结果落到实体（generated=false 时仅记 error，不进 FAILED）。
     * quotaKey 传 null：配额已在上传/重解析调用点显式扣减，此处失败由本类自行退款，避免双重扣费/退款。
     */
    private CareerAiGateway.AiCallResult runProfileAgent(Resume resume, String operationId) {
        CareerAiGateway.AiCallResult result = aiGateway.call(resume.getUserId(), null,
                "resume-parse", resume.getId(),
                CareerAiGateway.normalizeRequestId(null),
                "简历 AI 档案",
                () -> aiCareerClient.parseResume(new ResumeParseCommand(
                        resume.getUserId(), resume.getId(), resume.getRawText())).data());
        if (result.generated() && result.payload() != null && !result.payload().isNull()) {
            try {
                resume.attachProfile(objectMapper.writeValueAsString(result.payload()));
            } catch (Exception e) {
                resume.failedAiProfile("AI 档案序列化失败：" + e.getMessage());
            }
        } else {
            resume.failedAiProfile(result.error() == null ? "AI 档案未生成，可重试" : result.error());
            refundQuietly(resume, operationId);
        }
        return result;
    }

    private void refundQuietly(Resume resume, String operationId) {
        try {
            quotaClient.refundQuietly(resume.getUserId(), new UserAiQuotaClient.AiDebitCommand(
                    operationId + ":refund", QuotaKeys.RESUME_PARSE, "简历解析失败退款"));
        } catch (Exception e) {
            log.warn("简历解析退款失败 resumeId={}: {}", resume.getId(), e.getMessage());
        }
    }

    private void debit(String userId, String operationId) {
        try {
            unwrap(quotaClient.aiDebit(userId, new UserAiQuotaClient.AiDebitCommand(
                    operationId, QuotaKeys.RESUME_PARSE, "简历解析")));
        } catch (FeignException e) {
            if (e.status() == 402) {
                throw BusinessException.paymentRequired("INSUFFICIENT_QUOTA", "简历解析次数不足，请购买套餐后再试");
            }
            if (e.status() == 403) {
                throw BusinessException.forbidden("账号已被停用");
            }
            log.error("AI 配额扣减失败 userId={}: {}", userId, e.getMessage());
            throw new BusinessException(503, "USER_SERVICE_UNAVAILABLE", "用户服务暂不可用");
        }
    }

    private <T> T unwrap(ApiResponse<T> response) {
        if (response == null || !response.success()) {
            ApiError error = response == null ? null : response.error();
            throw BusinessException.badRequest(error == null ? "REMOTE_ERROR" : error.code(),
                    error == null ? "远程服务返回失败" : error.message());
        }
        return response.data();
    }
}
