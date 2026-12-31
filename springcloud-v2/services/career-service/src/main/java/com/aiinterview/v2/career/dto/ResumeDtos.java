package com.aiinterview.v2.career.dto;

import com.aiinterview.v2.career.entity.Resume;
import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;

/**
 * 简历视图：profile 为 AI 结构化档案（对象形式，未生成时为 null）。
 * rawText 仅详情接口返回（实时查看抽取原文）；列表/上传响应不带原文，避免大字段拖慢列表。
 * stage 为实时解析阶段：PROCESSING 下按原文是否已落库区分 EXTRACTING / ANALYZING；
 * 终态为 READY / AI_FAILED（原文已就绪但 AI 档案失败，可重试）/ FAILED。
 */
public final class ResumeDtos {

    /** 详情接口返回的原文上限（字符），超出截断并置 rawTextTruncated=true。 */
    static final int RAW_TEXT_VIEW_LIMIT = 100_000;

    private ResumeDtos() {
    }

    public record ResumeView(String id, int version, String filename, String fileType,
                             JsonNode profile, String status, String stage,
                             String rawText, boolean rawTextTruncated,
                             String error, Instant createdAt, Instant updatedAt) {

        public static ResumeView of(Resume resume, JsonNode profile) {
            return of(resume, profile, true);
        }

        public static ResumeView of(Resume resume, JsonNode profile, boolean includeRawText) {
            String raw = resume.getRawText();
            boolean hasRaw = raw != null && !raw.isBlank();
            String status = resume.getStatus().name();
            boolean hasProfile = profile != null && !profile.isNull();
            String error = resume.getError();
            String stage;
            if ("FAILED".equals(status)) {
                stage = "FAILED";
            } else if ("READY".equals(status)) {
                stage = hasProfile ? "READY" : (error != null && !error.isBlank() ? "AI_FAILED" : "READY");
            } else {
                stage = hasRaw ? "ANALYZING" : "EXTRACTING";
            }
            String rawText = null;
            boolean truncated = false;
            if (includeRawText && raw != null) {
                if (raw.length() > RAW_TEXT_VIEW_LIMIT) {
                    rawText = raw.substring(0, RAW_TEXT_VIEW_LIMIT);
                    truncated = true;
                } else {
                    rawText = raw;
                }
            }
            return new ResumeView(resume.getId(), resume.getVersion(), resume.getFilename(),
                    resume.getFileType(), profile, status, stage, rawText, truncated,
                    error, resume.getCreatedAt(), resume.getUpdatedAt());
        }
    }
}
