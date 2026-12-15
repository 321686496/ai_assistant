package com.aiinterview.v2.career.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/** 管道核心：申请（公司+职位+简历）。删除为软删，级联软删轮次/Offer 并解除面试关联。 */
@Entity
@Table(name = "applications")
public class Application {

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "user_id", nullable = false, length = 36)
    private String userId;

    @Column(name = "company_id", nullable = false, length = 36)
    private String companyId;

    @Column(name = "position_id", nullable = false, length = 36)
    private String positionId;

    @Column(name = "resume_id", length = 36)
    private String resumeId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private ApplicationStatus status = ApplicationStatus.WISHLIST;

    @Column(name = "expected_salary", length = 64)
    private String expectedSalary;

    @Column(nullable = false, columnDefinition = "text")
    private String notes = "";

    @Column(name = "applied_at")
    private Instant appliedAt;

    @Column(nullable = false)
    private boolean deleted = false;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Application() {
    }

    public static Application create(String id, String userId, String companyId, String positionId,
                                     String resumeId, String expectedSalary, String notes) {
        Application application = new Application();
        Instant now = Instant.now();
        application.id = id;
        application.userId = userId;
        application.companyId = companyId;
        application.positionId = positionId;
        application.resumeId = resumeId == null || resumeId.isBlank() ? null : resumeId;
        application.expectedSalary = expectedSalary == null || expectedSalary.isBlank() ? null : expectedSalary;
        application.notes = notes == null ? "" : notes;
        application.createdAt = now;
        application.updatedAt = now;
        return application;
    }

    public void changeStatus(ApplicationStatus target) {
        this.status = target;
        if (target == ApplicationStatus.APPLIED && this.appliedAt == null) {
            this.appliedAt = Instant.now();
        }
        this.updatedAt = Instant.now();
    }

    public void update(String resumeId, String expectedSalary, String notes) {
        if (resumeId != null) {
            this.resumeId = resumeId.isBlank() ? null : resumeId;
        }
        if (expectedSalary != null) {
            this.expectedSalary = expectedSalary.isBlank() ? null : expectedSalary;
        }
        if (notes != null) {
            this.notes = notes;
        }
        this.updatedAt = Instant.now();
    }

    public void softDelete() {
        this.deleted = true;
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

    public String getPositionId() {
        return positionId;
    }

    public String getResumeId() {
        return resumeId;
    }

    public ApplicationStatus getStatus() {
        return status;
    }

    public String getExpectedSalary() {
        return expectedSalary;
    }

    public String getNotes() {
        return notes;
    }

    public Instant getAppliedAt() {
        return appliedAt;
    }

    public boolean isDeleted() {
        return deleted;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
