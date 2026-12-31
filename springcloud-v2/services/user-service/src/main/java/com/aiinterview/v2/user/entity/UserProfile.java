package com.aiinterview.v2.user.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;

/**
 * 用户档案与额度账户（auth 服务负责凭据，这里只存展示信息与可用量）。
 * 余额分为三个独立池：面试时长 quotaMinutes、复盘/AI 次数 reportCredits、简历解析次数 resumeParseCredits。
 */
@Entity
@Table(name = "user_profile")
public class UserProfile {

    @Id
    @Column(length = 36)
    private String id;

    @Column(nullable = false, length = 255)
    private String email = "";

    @Column(nullable = false, length = 64)
    private String nickname = "";

    @Column(nullable = false, length = 32)
    private String plan = "free";

    @Column(name = "plan_expires_at")
    private Instant planExpiresAt;

    @Column(name = "quota_minutes", nullable = false)
    private int quotaMinutes;

    @Column(name = "report_credits", nullable = false)
    private int reportCredits;

    @Column(name = "resume_parse_credits", nullable = false)
    private int resumeParseCredits;

    @Column(name = "is_active", nullable = false)
    private boolean active = true;

    @Column(name = "is_admin", nullable = false)
    private boolean admin;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    @Version
    @Column(nullable = false)
    private long version;

    protected UserProfile() {
    }

    public static UserProfile create(String id, String email, String nickname, boolean admin,
                                     int quotaMinutes, int reportCredits, int resumeParseCredits) {
        UserProfile profile = new UserProfile();
        profile.id = id;
        profile.email = email == null ? "" : email;
        profile.nickname = nickname == null ? "" : nickname;
        profile.admin = admin;
        profile.quotaMinutes = quotaMinutes;
        profile.reportCredits = reportCredits;
        profile.resumeParseCredits = resumeParseCredits;
        return profile;
    }

    public void applyDebit(int minutes, int credits) {
        this.quotaMinutes -= minutes;
        this.reportCredits -= credits;
        this.updatedAt = Instant.now();
    }

    /** 简历解析独立扣减，不影响复盘次数。 */
    public void applyResumeDebit(int resumeParseCredits) {
        this.resumeParseCredits -= resumeParseCredits;
        this.updatedAt = Instant.now();
    }

    /** 简历解析独立返还。 */
    public void applyResumeGrant(int resumeParseCredits) {
        this.resumeParseCredits += resumeParseCredits;
        this.updatedAt = Instant.now();
    }

    public void applyGrant(String plan, Instant expiresAt, int minutes, int credits, int resumeParseCredits) {
        if (plan != null && !plan.isBlank()) {
            this.plan = plan;
        }
        if (expiresAt != null) {
            this.planExpiresAt = expiresAt;
        }
        this.quotaMinutes += minutes;
        this.reportCredits += credits;
        this.resumeParseCredits += resumeParseCredits;
        this.updatedAt = Instant.now();
    }

    public void rename(String nickname) {
        this.nickname = nickname;
        this.updatedAt = Instant.now();
    }

    public void updateAdminFields(String plan, Instant expiresAt, Integer quotaMinutes, Integer reportCredits,
                                  Integer resumeParseCredits, Boolean active) {
        if (plan != null && !plan.isBlank()) {
            this.plan = plan;
        }
        if (expiresAt != null) {
            this.planExpiresAt = expiresAt;
        }
        if (quotaMinutes != null) {
            this.quotaMinutes = quotaMinutes;
        }
        if (reportCredits != null) {
            this.reportCredits = reportCredits;
        }
        if (resumeParseCredits != null) {
            this.resumeParseCredits = resumeParseCredits;
        }
        if (active != null) {
            this.active = active;
        }
        this.updatedAt = Instant.now();
    }

    public String getId() {
        return id;
    }

    public String getEmail() {
        return email;
    }

    public String getNickname() {
        return nickname;
    }

    public String getPlan() {
        return plan;
    }

    public Instant getPlanExpiresAt() {
        return planExpiresAt;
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

    public boolean isActive() {
        return active;
    }

    public boolean isAdmin() {
        return admin;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
