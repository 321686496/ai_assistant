package com.aiinterview.v2.career.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/** 面试轮次：日程提醒 + 完成后可关联真实面试记录；roundType 可扩展（WRITTEN/TECH1/TECH2/CROSS/HR/FINAL…）。 */
@Entity
@Table(name = "interview_rounds")
public class InterviewRound {

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "application_id", nullable = false, length = 36)
    private String applicationId;

    @Column(name = "round_type", nullable = false, length = 32)
    private String roundType = "TECH1";

    @Column(name = "scheduled_at")
    private Instant scheduledAt;

    @Column(name = "location_or_link", nullable = false, length = 512)
    private String locationOrLink = "";

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private RoundStatus status = RoundStatus.PLANNED;

    @Column(name = "briefing_json", columnDefinition = "text")
    private String briefingJson;

    @Column(nullable = false, columnDefinition = "text")
    private String notes = "";

    @Column(nullable = false)
    private boolean deleted = false;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected InterviewRound() {
    }

    public static InterviewRound create(String id, String applicationId, String roundType,
                                        Instant scheduledAt, String locationOrLink, String notes) {
        InterviewRound round = new InterviewRound();
        Instant now = Instant.now();
        round.id = id;
        round.applicationId = applicationId;
        round.roundType = roundType == null || roundType.isBlank() ? "TECH1" : roundType.trim();
        round.scheduledAt = scheduledAt;
        round.locationOrLink = locationOrLink == null ? "" : locationOrLink;
        round.notes = notes == null ? "" : notes;
        round.createdAt = now;
        round.updatedAt = now;
        return round;
    }

    public void changeStatus(RoundStatus target) {
        this.status = target;
        this.updatedAt = Instant.now();
    }

    public void update(String roundType, Instant scheduledAt, String locationOrLink, String notes) {
        if (roundType != null && !roundType.isBlank()) {
            this.roundType = roundType.trim();
        }
        if (scheduledAt != null) {
            this.scheduledAt = scheduledAt;
        }
        if (locationOrLink != null) {
            this.locationOrLink = locationOrLink;
        }
        if (notes != null) {
            this.notes = notes;
        }
        this.updatedAt = Instant.now();
    }

    public void attachBriefing(String briefingJson) {
        this.briefingJson = briefingJson;
        this.updatedAt = Instant.now();
    }

    public void softDelete() {
        this.deleted = true;
        this.updatedAt = Instant.now();
    }

    public String getId() {
        return id;
    }

    public String getApplicationId() {
        return applicationId;
    }

    public String getRoundType() {
        return roundType;
    }

    public Instant getScheduledAt() {
        return scheduledAt;
    }

    public String getLocationOrLink() {
        return locationOrLink;
    }

    public RoundStatus getStatus() {
        return status;
    }

    public String getBriefingJson() {
        return briefingJson;
    }

    public String getNotes() {
        return notes;
    }

    public boolean isDeleted() {
        return deleted;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
