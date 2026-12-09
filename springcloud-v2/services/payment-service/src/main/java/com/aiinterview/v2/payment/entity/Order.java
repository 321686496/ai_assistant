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
}
