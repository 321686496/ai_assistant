package com.aiinterview.v2.career.service;

import com.aiinterview.v2.career.dto.ResumeDtos.ResumeView;
import com.aiinterview.v2.career.entity.Resume;
import com.aiinterview.v2.career.repository.ApplicationRepository;
import com.aiinterview.v2.career.repository.ResumeRepository;
import com.aiinterview.v2.career.storage.MinioFileStorage;
import com.aiinterview.v2.common.error.BusinessException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * 简历多版本管理：上传（配额扣减 + MinIO 落盘 + 异步解析）、查询、下载、删除。
 */
@Service
public class ResumeService {

    private static final Logger log = LoggerFactory.getLogger(ResumeService.class);
    private static final Set<String> SUPPORTED_TYPES = Set.of("txt", "md", "markdown", "pdf", "docx");

    private final ResumeRepository resumes;
    private final ApplicationRepository applications;
    private final MinioFileStorage storage;
    private final ResumeParseService parseService;
    private final long maxFileBytes;
    private final ObjectMapper objectMapper;

    public ResumeService(ResumeRepository resumes, ApplicationRepository applications,
                         MinioFileStorage storage, ResumeParseService parseService,
                         @Value("${ai.career.parse.max-file-size-bytes:20971520}") long maxFileBytes,
                         ObjectMapper objectMapper) {
        this.resumes = resumes;
        this.applications = applications;
        this.storage = storage;
        this.parseService = parseService;
        this.maxFileBytes = maxFileBytes;
        this.objectMapper = objectMapper;
    }

    /** 列表不携带抽取原文（大字段），原文通过详情接口按需获取用于实时查看。 */
    @Transactional(readOnly = true)
    public List<ResumeView> list(String userId) {
        return resumes.findByUserIdOrderByVersionDesc(userId).stream()
                .map(resume -> toView(resume, false)).toList();
    }

    /** 详情包含抽取原文与实时阶段，前端实时查看弹窗轮询该接口。 */
    @Transactional(readOnly = true)
    public ResumeView get(String userId, String resumeId) {
        return toView(requireOwned(userId, resumeId), true);
    }

    /**
     * 上传：扣 1 次 resumeParse 配额（operationId 幂等），MinIO 落盘后触发异步解析。
     * 配额不足时不产生任何落盘副作用（先扣减再上传）。
     */
    @Transactional
    public ResumeView upload(String userId, MultipartFile file, String requestId) {
        if (file == null || file.isEmpty()) {
            throw BusinessException.badRequest("EMPTY_FILE", "请选择要上传的简历文件");
        }
        if (file.getSize() > maxFileBytes) {
            throw BusinessException.badRequest("FILE_TOO_LARGE", "简历文件大小超出限制");
        }
        String filename = safeFilename(file.getOriginalFilename());
        String type = fileType(filename);
        if (!SUPPORTED_TYPES.contains(type)) {
            throw BusinessException.badRequest("UNSUPPORTED_TYPE", "仅支持 txt、md、pdf、docx 文件");
        }
        String resumeId = UUID.randomUUID().toString();
        int version = resumes.findTopByUserIdOrderByVersionDesc(userId)
                .map(Resume::getVersion).orElse(0) + 1;
        String operationId = "career:resume-parse:" + resumeId + ":"
                + CareerAiGateway.normalizeRequestId(requestId);
        boolean debited = false;
        try {
            // 配额扣减失败（402/403）会在此抛出，尚未落盘
            parseService.debitParseQuota(userId, operationId);
            debited = true;
            String path = "resumes/" + userId + "/" + resumeId + "/" + filename;
            storage.upload(path, bytes(file), contentType(type));
            Resume resume = Resume.processing(resumeId, userId, version, filename, type);
            resume.attachFilePath(path);
            resumes.save(resume);
            ResumeView view = toView(resume, false);
            dispatchParse(resumeId);
            return view;
        } catch (BusinessException e) {
            // 扣减成功但落盘/落库失败时退款，避免用户为失败的上传扣费
            if (debited) {
                parseService.refundParseQuotaQuietly(userId, operationId);
            }
            throw e;
        }
    }

    /**
     * 解析任务在上传事务提交后才投递：异步线程独立开事务读简历，提交前投递会读不到记录。
     * 无事务上下文（单测直接调用）时立即投递。
     */
    private void dispatchParse(String resumeId) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    parseService.parseAsync(resumeId);
                }
            });
        } else {
            parseService.parseAsync(resumeId);
        }
    }

    @Transactional(readOnly = true)
    public byte[] file(String userId, String resumeId) {
        Resume resume = requireOwned(userId, resumeId);
        if (resume.getFilePath() == null || resume.getFilePath().isBlank()) {
            throw BusinessException.notFound("FILE_NOT_FOUND", "简历文件不存在");
        }
        return storage.download(resume.getFilePath());
    }

    @Transactional
    public void delete(String userId, String resumeId) {
        Resume resume = requireOwned(userId, resumeId);
        if (applications.existsByResumeIdAndDeletedFalse(resumeId)) {
            throw BusinessException.conflict("RESUME_IN_USE", "简历存在关联的申请，无法删除");
        }
        resumes.delete(resume);
        storage.delete(resume.getFilePath());
    }

    /** Task 11/12 与本 Task 的 AI 端点复用：取出 profile JSON 节点（可空）。 */
    @Transactional(readOnly = true)
    public JsonNode profileNode(String userId, String resumeId) {
        Resume resume = requireOwned(userId, resumeId);
        return parseJsonOrNull(resume.getProfileJson());
    }

    @Transactional(readOnly = true)
    public Resume requireOwned(String userId, String resumeId) {
        return resumes.findByIdAndUserId(resumeId, userId)
                .orElseThrow(() -> BusinessException.notFound("RESUME_NOT_FOUND", "简历不存在"));
    }

    private ResumeView toView(Resume resume, boolean includeRawText) {
        return ResumeView.of(resume, parseJsonOrNull(resume.getProfileJson()), includeRawText);
    }

    private JsonNode parseJsonOrNull(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readTree(json);
        } catch (Exception e) {
            log.warn("简历 profile JSON 解析失败，按空处理: {}", e.getMessage());
            return null;
        }
    }

    private static byte[] bytes(MultipartFile file) {
        try {
            return file.getBytes();
        } catch (Exception e) {
            throw BusinessException.badRequest("FILE_READ_FAILED", "简历文件读取失败");
        }
    }

    private static String contentType(String type) {
        return switch (type) {
            case "pdf" -> "application/pdf";
            case "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
            default -> "text/plain;charset=utf-8";
        };
    }

    private static String fileType(String filename) {
        int dot = filename.lastIndexOf('.');
        if (dot < 0 || dot == filename.length() - 1) {
            return "";
        }
        return filename.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    private static String safeFilename(String original) {
        String name = original == null || original.isBlank() ? "resume.txt" : original;
        try {
            name = java.nio.file.Paths.get(name).getFileName().toString();
        } catch (Exception ignored) {
            // 非法路径时退回原始文件名
        }
        return name.length() <= 255 ? name : name.substring(name.length() - 255);
    }
}
