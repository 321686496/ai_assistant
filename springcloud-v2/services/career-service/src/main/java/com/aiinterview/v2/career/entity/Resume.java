package com.aiinterview.v2.career.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/** 简历多版本：上传后异步解析，状态机 PROCESSING/READY/FAILED（对齐 knowledge-service）。 */
@Entity
@Table(name = "resumes")
public class Resume {

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "user_id", nullable = false, length = 36)
    private String userId;

    @Column(nullable = false)
    private int version;

    @Column(nullable = false)
    private String filename;

    @Column(name = "file_type", nullable = false, length = 16)
    private String fileType;

    @Column(name = "file_path", nullable = false, length = 512)
    private String filePath = "";

    @Column(name = "raw_text", columnDefinition = "text")
    private String rawText;

    @Column(name = "profile_json", columnDefinition = "text")
    private String profileJson;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private ResumeStatus status = ResumeStatus.PROCESSING;

    @Column(nullable = false, length = 500)
    private String error = "";

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Resume() {
    }

    public static Resume processing(String id, String userId, int version, String filename, String fileType) {
        Resume resume = new Resume();
        Instant now = Instant.now();
        resume.id = id;
        resume.userId = userId;
        resume.version = version;
        resume.filename = filename;
        resume.fileType = fileType;
        resume.createdAt = now;
        resume.updatedAt = now;
        return resume;
    }

    public void attachFilePath(String filePath) {
        this.filePath = filePath;
        this.updatedAt = Instant.now();
    }

    public void attachRawText(String rawText) {
        this.rawText = rawText;
        this.updatedAt = Instant.now();
    }

    /** AI 档案落库并置 READY（AI 失败走 failedAiProfile，不进 FAILED）。 */
    public void attachProfile(String profileJson) {
        this.profileJson = profileJson;
        this.status = ResumeStatus.READY;
        this.error = "";
        this.updatedAt = Instant.now();
    }

    /** AI 档案生成失败：文本已就绪故仍 READY，页面展示"未生成可重试"。 */
    public void failedAiProfile(String message) {
        this.status = ResumeStatus.READY;
        this.error = truncate(message);
        this.updatedAt = Instant.now();
    }

    public void failed(String message) {
        this.status = ResumeStatus.FAILED;
        this.error = truncate(message);
        this.updatedAt = Instant.now();
    }

    private static String truncate(String message) {
        String value = message == null ? "" : message;
        return value.length() <= 500 ? value : value.substring(0, 500);
    }

    public String getId() {
        return id;
    }

    public String getUserId() {
        return userId;
    }

    public int getVersion() {
        return version;
    }

    public String getFilename() {
        return filename;
    }

    public String getFileType() {
        return fileType;
    }

    public String getFilePath() {
        return filePath;
    }

    public String getRawText() {
        return rawText;
    }

    public String getProfileJson() {
        return profileJson;
    }

    public ResumeStatus getStatus() {
        return status;
    }

    public String getError() {
        return error;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
