package com.aiinterview.v2.report.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * 报告实体：interview_id 唯一，重生成覆盖；失败时保留错误信息供前端重试。
 */
@Entity
@Table(name = "reports")
public class Report {

    public static final String PENDING = "PENDING";
    public static final String READY = "READY";
    public static final String FAILED = "FAILED";

    @Id
    @Column(name = "interview_id", length = 36)
    private String interviewId;

    @Column(name = "user_id", nullable = false, length = 36)
    private String userId;

    @Column(nullable = false, length = 16)
    private String status;

    @Column(name = "total_score")
    private Integer totalScore;

    @Column(name = "report_json", nullable = false, columnDefinition = "text")
    private String reportJson;

    @Column(nullable = false, length = 64)
    private String model;

    @Column(nullable = false, length = 500)
    private String error;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Report() {
    }

    public static Report pending(String interviewId, String userId) {
        Report report = new Report();
        Instant now = Instant.now();
        report.interviewId = interviewId;
        report.userId = userId;
        report.status = PENDING;
        report.reportJson = "";
        report.model = "";
        report.error = "";
        report.createdAt = now;
        report.updatedAt = now;
        return report;
    }

    public void markReady(int totalScore, String reportJson, String model) {
        this.status = READY;
        this.totalScore = totalScore;
        this.reportJson = reportJson == null ? "" : reportJson;
        this.model = model == null ? "" : model;
        this.error = "";
        this.updatedAt = Instant.now();
    }

    public void markFailed(String message) {
        this.status = FAILED;
        this.error = truncate(message);
        this.updatedAt = Instant.now();
    }

    public void markPending() {
        this.status = PENDING;
        this.error = "";
        this.updatedAt = Instant.now();
    }

    private static String truncate(String value) {
        if (value == null) {
            return "";
        }
        return value.length() <= 500 ? value : value.substring(0, 500);
    }

    public String getInterviewId() {
        return interviewId;
    }

    public String getUserId() {
        return userId;
    }

    public String getStatus() {
        return status;
    }

    public Integer getTotalScore() {
        return totalScore;
    }

    public String getReportJson() {
        return reportJson;
    }

    public String getModel() {
        return model;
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
