package com.aiinterview.v2.payment.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * 支付回调事件：event_id 全局唯一，插入成功才算抢到处理权。
 */
@Entity
@Table(name = "callback_events")
public class CallbackEvent {

    @Id
    @Column(name = "event_id", length = 128)
    private String eventId;

    @Column(name = "order_id", nullable = false, length = 36)
    private String orderId;

    @Column(nullable = false, length = 32)
    private String channel;

    @Column(columnDefinition = "text")
    private String payload;

    @Column(name = "processed_at")
    private Instant processedAt;

    protected CallbackEvent() {
    }

    public CallbackEvent(String eventId, String orderId, String channel, String payload) {
        this.eventId = eventId;
        this.orderId = orderId;
        this.channel = channel;
        this.payload = payload;
    }

    public void markProcessed() {
        this.processedAt = Instant.now();
    }

    public String getEventId() {
        return eventId;
    }

    public String getOrderId() {
        return orderId;
    }

    public String getChannel() {
        return channel;
    }

    public String getPayload() {
        return payload;
    }

    public Instant getProcessedAt() {
        return processedAt;
    }
}
