package com.aiinterview.v2.payment.entity;

import com.aiinterview.v2.payment.service.OrderStateMachine;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * 订单：状态只允许 PENDING -> PAID / CANCELLED，支付后记录发放引用用于对账。
 */
@Entity
@Table(name = "orders")
public class Order {

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "user_id", nullable = false, length = 36)
    private String userId;

    @Column(name = "plan_code", nullable = false, length = 32)
    private String planCode;

    @Column(name = "amount_cents", nullable = false)
    private int amountCents;

    @Column(nullable = false, length = 16)
    private String status;

    @Column(nullable = false, length = 32)
    private String channel;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "paid_at")
    private Instant paidAt;

    @Column(name = "grant_ref", length = 64)
    private String grantRef;

    @Column(name = "plan_name", nullable = false, length = 128)
    private String planName = "";

    @Column(name = "duration_days")
    private Integer durationDays;

    @Column(name = "quota_minutes")
    private Integer quotaMinutes;

    @Column(name = "report_credits")
    private Integer reportCredits;

    @Column(name = "resume_parse_credits")
    private Integer resumeParseCredits;

    protected Order() {
    }

    public static Order pending(String id, String userId, String planCode, int amountCents, String channel) {
        Order order = new Order();
        order.id = id;
        order.userId = userId;
        order.planCode = planCode;
        order.amountCents = amountCents;
        order.status = OrderStateMachine.PENDING;
        order.channel = channel;
        return order;
    }

    /** 下单时快照套餐名称与权益，后续套餐调整不影响历史订单展示与发放。 */
    public void snapshotPlan(String planName, int durationDays, int quotaMinutes,
                             int reportCredits, int resumeParseCredits) {
        this.planName = planName == null ? "" : planName;
        this.durationDays = durationDays;
        this.quotaMinutes = quotaMinutes;
        this.reportCredits = reportCredits;
        this.resumeParseCredits = resumeParseCredits;
    }

    public void markPaid() {
        this.status = OrderStateMachine.PAID;
        this.paidAt = Instant.now();
    }

    public void cancel() {
        this.status = OrderStateMachine.CANCELLED;
    }

    public void assignGrantRef(String grantRef) {
        this.grantRef = grantRef;
    }

    public String getId() {
        return id;
    }

    public String getUserId() {
        return userId;
    }

    public String getPlanCode() {
        return planCode;
    }

    public int getAmountCents() {
        return amountCents;
    }

    public String getStatus() {
        return status;
    }

    public String getChannel() {
        return channel;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getPaidAt() {
        return paidAt;
    }

    public String getGrantRef() {
        return grantRef;
    }

    public String getPlanName() {
        return planName;
    }

    public Integer getDurationDays() {
        return durationDays;
    }

    public Integer getQuotaMinutes() {
        return quotaMinutes;
    }

    public Integer getReportCredits() {
        return reportCredits;
    }

    public Integer getResumeParseCredits() {
        return resumeParseCredits;
    }
}
