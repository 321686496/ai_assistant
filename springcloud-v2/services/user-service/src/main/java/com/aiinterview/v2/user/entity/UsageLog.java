package com.aiinterview.v2.user.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

/**
 * 权益流水：按次记录额度变动，便于用户查看权益获取与使用记录、后台统计。
 * minutes/credits/resumeCredits 对扣减、退款、发放均为正数（方向由 kind 表示，ADMIN_ADJUST 为带符号差值）；
 * balance* 为本次变动后的各池余额。
 */
@Entity
@Table(name = "usage_log")
public class UsageLog {

    @Id
    @Column(length = 36)
    private String id = UUID.randomUUID().toString();

    @Column(name = "user_id", nullable = false, length = 36)
    private String userId;

    @Column(nullable = false, length = 24)
    private String kind;

    @Column(nullable = false)
    private int minutes;

    @Column(nullable = false)
    private int credits;

    @Column(name = "resume_credits", nullable = false)
    private int resumeCredits;

    @Column(name = "balance_minutes", nullable = false)
    private int balanceMinutes;

    @Column(name = "balance_credits", nullable = false)
    private int balanceCredits;

    @Column(name = "balance_resume_credits", nullable = false)
    private int balanceResumeCredits;

    @Column(name = "ref_id", length = 96)
    private String refId;

    @Column(length = 255)
    private String note;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    protected UsageLog() {
    }

    public UsageLog(String userId, String kind, int minutes, int credits,
                    int balanceMinutes, int balanceCredits, int resumeCredits, int balanceResumeCredits,
                    String refId, String note) {
        this.userId = userId;
        this.kind = kind;
        this.minutes = minutes;
        this.credits = credits;
        this.balanceMinutes = balanceMinutes;
        this.balanceCredits = balanceCredits;
        this.resumeCredits = resumeCredits;
        this.balanceResumeCredits = balanceResumeCredits;
        this.refId = refId;
        this.note = note;
    }

    public String getId() {
        return id;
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

    public int getResumeCredits() {
        return resumeCredits;
    }

    public int getBalanceMinutes() {
        return balanceMinutes;
    }

    public int getBalanceCredits() {
        return balanceCredits;
    }

    public int getBalanceResumeCredits() {
        return balanceResumeCredits;
    }

    public String getRefId() {
        return refId;
    }

    public String getNote() {
        return note;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
