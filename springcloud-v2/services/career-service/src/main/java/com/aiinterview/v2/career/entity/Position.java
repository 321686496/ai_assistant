package com.aiinterview.v2.career.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/** 职位：可独立存在（companyId 可空），analysisJson 为 AI 解析产出（可空可人工覆盖）。 */
@Entity
@Table(name = "positions")
public class Position {

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "user_id", nullable = false, length = 36)
    private String userId;

    @Column(name = "company_id", length = 36)
    private String companyId;

    @Column(nullable = false)
    private String title;

    @Column(name = "jd_text", nullable = false, columnDefinition = "text")
    private String jdText = "";

    @Column(name = "analysis_json", columnDefinition = "text")
    private String analysisJson;

    @Column(name = "source_url", length = 512)
    private String sourceUrl;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private PositionStatus status = PositionStatus.OPEN;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Position() {
    }

    public static Position create(String id, String userId, String companyId, String title,
                                  String jdText, String sourceUrl) {
        Position position = new Position();
        Instant now = Instant.now();
        position.id = id;
        position.userId = userId;
        position.companyId = companyId == null || companyId.isBlank() ? null : companyId;
        position.title = title;
        position.jdText = jdText == null ? "" : jdText;
        position.sourceUrl = sourceUrl == null || sourceUrl.isBlank() ? null : sourceUrl;
        position.createdAt = now;
        position.updatedAt = now;
        return position;
    }

    public void update(String title, String jdText, String sourceUrl, String companyId) {
        if (title != null && !title.isBlank()) {
            this.title = title.trim();
        }
        if (jdText != null) {
            this.jdText = jdText;
            // JD 变更视为内容失效，旧 AI 解析不再可靠，置空等待重新分析
            this.analysisJson = null;
        }
        if (sourceUrl != null) {
            this.sourceUrl = sourceUrl == null || sourceUrl.isBlank() ? null : sourceUrl;
        }
        if (companyId != null) {
            this.companyId = companyId.isBlank() ? null : companyId;
        }
        this.updatedAt = Instant.now();
    }

    /** AI 解析结果落库（JSON 字符串），用户可覆盖修改、修改后不触发重解析。 */
    public void attachAnalysis(String analysisJson) {
        this.analysisJson = analysisJson;
        this.updatedAt = Instant.now();
    }

    public void changeStatus(PositionStatus status) {
        this.status = status;
        this.updatedAt = Instant.now();
    }

    public String getId() {
        return id;
    }

    public String getUserId() {
        return userId;
    }

    public String getCompanyId() {
        return companyId;
    }

    public String getTitle() {
        return title;
    }

    public String getJdText() {
        return jdText;
    }

    public String getAnalysisJson() {
        return analysisJson;
    }

    public String getSourceUrl() {
        return sourceUrl;
    }

    public PositionStatus getStatus() {
        return status;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
