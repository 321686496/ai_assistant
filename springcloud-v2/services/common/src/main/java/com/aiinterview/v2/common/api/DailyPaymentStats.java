package com.aiinterview.v2.common.api;

/** An aggregate of paid orders for one reporting day. */
public record DailyPaymentStats(long paidOrders, long revenueCents) {
}
