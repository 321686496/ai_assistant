package com.aiinterview.v2.career.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/** Offer：挂在某申请下；金额字段首版用字符串承载（用户自由输入，不做币种建模）。 */
@Entity
@Table(name = "offers")
public class Offer {

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "application_id", nullable = false, length = 36)
    private String applicationId;

    @Column(name = "base_salary", nullable = false, length = 64)
    private String baseSalary = "";

    @Column(nullable = false, length = 64)
    private String bonus = "";

    @Column(nullable = false, length = 255)
    private String equity = "";

    @Column(nullable = false, columnDefinition = "text")
    private String benefits = "";

    @Column(nullable = false, length = 128)
    private String location = "";

    @Column(name = "received_at", nullable = false)
    private Instant receivedAt;

    @Column(name = "deadline_at")
    private Instant deadlineAt;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private OfferStatus status = OfferStatus.RECEIVED;

    @Column(name = "analysis_json", columnDefinition = "text")
    private String analysisJson;

    @Column(nullable = false)
    private boolean deleted = false;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Offer() {
    }

    public static Offer create(String id, String applicationId, String baseSalary, String bonus,
                               String equity, String benefits, String location,
                               Instant receivedAt, Instant deadlineAt) {
        Offer offer = new Offer();
        Instant now = Instant.now();
        offer.id = id;
        offer.applicationId = applicationId;
        offer.baseSalary = baseSalary == null ? "" : baseSalary;
        offer.bonus = bonus == null ? "" : bonus;
        offer.equity = equity == null ? "" : equity;
        offer.benefits = benefits == null ? "" : benefits;
        offer.location = location == null ? "" : location;
        offer.receivedAt = receivedAt == null ? now : receivedAt;
        offer.deadlineAt = deadlineAt;
        offer.createdAt = now;
        offer.updatedAt = now;
        return offer;
    }

    public void update(String baseSalary, String bonus, String equity, String benefits,
                       String location, Instant deadlineAt) {
        if (baseSalary != null) {
            this.baseSalary = baseSalary;
        }
        if (bonus != null) {
            this.bonus = bonus;
        }
        if (equity != null) {
            this.equity = equity;
        }
        if (benefits != null) {
            this.benefits = benefits;
        }
        if (location != null) {
            this.location = location;
        }
        if (deadlineAt != null) {
            this.deadlineAt = deadlineAt;
        }
        this.updatedAt = Instant.now();
    }

    public void changeStatus(OfferStatus target) {
        this.status = target;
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

    public String getBaseSalary() {
        return baseSalary;
    }

    public String getBonus() {
        return bonus;
    }

    public String getEquity() {
        return equity;
    }

    public String getBenefits() {
        return benefits;
    }

    public String getLocation() {
        return location;
    }

    public Instant getReceivedAt() {
        return receivedAt;
    }

    public Instant getDeadlineAt() {
        return deadlineAt;
    }

    public OfferStatus getStatus() {
        return status;
    }

    public boolean isDeleted() {
        return deleted;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
