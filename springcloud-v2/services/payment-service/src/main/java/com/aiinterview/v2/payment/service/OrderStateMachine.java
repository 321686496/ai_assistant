package com.aiinterview.v2.payment.service;

/**
 * 订单状态常量：只允许 pending -> paid / cancelled。
 */
public final class OrderStateMachine {

    public static final String PENDING = "pending";
    public static final String PAID = "paid";
    public static final String CANCELLED = "cancelled";

    private OrderStateMachine() {
    }
}
