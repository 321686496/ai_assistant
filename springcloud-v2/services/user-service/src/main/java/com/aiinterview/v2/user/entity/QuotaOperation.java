package com.aiinterview.v2.user.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * 额度操作幂等表：同一 operationId 只会生效一次。
 */
@Entity
@Table(name = "quota_operation")
public class QuotaOperation {

    @Id
    @Column(name = "operation_id", length = 96)
    private String operationId;

    @Column(name = "user_id", nullable = false, length = 36)
    private String userId;

    @Column(nullable = false, length = 16)
    private String kind;

    @Column(nullable = false)
    private int minutes;

    @Column(nullable = false)
    private int credits;

    @Column(name = "balance_minutes", nullable = false)
    private int balanceMinutes;

    @Column(name = "balance_credits", nullable = false)
    private int balanceCredits;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    protected QuotaOperation() {
    }

    public QuotaOperation(String operationId, String userId, String kind, int minutes, int credits,
                          int balanceMinutes, int balanceCredits) {
        this.operationId = operationId;
        this.userId = userId;
        this.kind = kind;
        this.minutes = minutes;
        this.credits = credits;
        this.balanceMinutes = balanceMinutes;
        this.balanceCredits = balanceCredits;
    }

    public String getOperationId() {
        return operationId;
    }

    public String getUserId() {
        return userId;
    }

    public String getKind() {
        return kind;
    }

    public int getMinutes() {
        return minutes;
    }

    public int getCredits() {
        return credits;
    }

    public int getBalanceMinutes() {
        return balanceMinutes;
    }

    public int getBalanceCredits() {
        return balanceCredits;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
