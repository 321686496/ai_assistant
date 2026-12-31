package com.aiinterview.v2.payment.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * 套餐：价格与权益额度是下单时的唯一依据。
 */
@Entity
@Table(name = "plans")
public class Plan {

    @Id
    @Column(length = 32)
    private String code;

    @Column(nullable = false, length = 128)
    private String name;

    @Column(nullable = false, length = 255)
    private String description = "";

    @Column(name = "price_cents", nullable = false)
    private int priceCents;

    @Column(name = "duration_days", nullable = false)
    private int durationDays;

    @Column(name = "quota_minutes", nullable = false)
    private int quotaMinutes;

    @Column(name = "report_credits", nullable = false)
    private int reportCredits;

    @Column(name = "resume_parse_credits", nullable = false)
    private int resumeParseCredits;

    @Column(name = "features_json", columnDefinition = "text")
    private String featuresJson;

    @Column(name = "sort", nullable = false)
    private int sort;

    @Column(name = "active", nullable = false)
    private boolean active = true;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    protected Plan() {
    }

    public static Plan create(String code, String name, String description, int priceCents, int durationDays,
                              int quotaMinutes, int reportCredits, int resumeParseCredits,
                              String featuresJson, int sort) {
        Plan plan = new Plan();
        plan.code = code;
        plan.name = name;
        plan.description = description;
        plan.priceCents = priceCents;
        plan.durationDays = durationDays;
        plan.quotaMinutes = quotaMinutes;
        plan.reportCredits = reportCredits;
        plan.resumeParseCredits = resumeParseCredits;
        plan.featuresJson = featuresJson;
        plan.sort = sort;
        plan.active = true;
        return plan;
    }

    public void update(String name, String description, int priceCents, int durationDays, int quotaMinutes,
                       int reportCredits, int resumeParseCredits, String featuresJson, int sort, boolean active) {
        this.name = name;
        this.description = description;
        this.priceCents = priceCents;
        this.durationDays = durationDays;
        this.quotaMinutes = quotaMinutes;
        this.reportCredits = reportCredits;
        this.resumeParseCredits = resumeParseCredits;
        this.featuresJson = featuresJson;
        this.sort = sort;
        this.active = active;
    }

    public void setActive(boolean active) {
        this.active = active;
    }

    public String getCode() {
        return code;
    }

    public String getName() {
        return name;
    }

    public String getDescription() {
        return description;
    }

    public int getPriceCents() {
        return priceCents;
    }

    public int getDurationDays() {
        return durationDays;
    }

    public int getQuotaMinutes() {
        return quotaMinutes;
    }

    public int getReportCredits() {
        return reportCredits;
    }

    public int getResumeParseCredits() {
        return resumeParseCredits;
    }

    public String getFeaturesJson() {
        return featuresJson;
    }

    public int getSort() {
        return sort;
    }

    public boolean isActive() {
        return active;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
