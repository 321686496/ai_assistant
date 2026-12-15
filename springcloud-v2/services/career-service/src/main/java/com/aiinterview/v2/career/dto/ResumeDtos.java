package com.aiinterview.v2.career.dto;

import com.aiinterview.v2.career.entity.Resume;
import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;

/** 简历视图：profile 为 AI 结构化档案（对象形式，未生成时为 null）。 */
public final class ResumeDtos {

    private ResumeDtos() {
    }

    public record ResumeView(String id, int version, String filename, String fileType,
                             JsonNode profile, String status, String error, Instant createdAt) {

        public static ResumeView of(Resume resume, JsonNode profile) {
            return new ResumeView(resume.getId(), resume.getVersion(), resume.getFilename(),
                    resume.getFileType(), profile, resume.getStatus().name(),
                    resume.getError(), resume.getCreatedAt());
        }
    }
}
