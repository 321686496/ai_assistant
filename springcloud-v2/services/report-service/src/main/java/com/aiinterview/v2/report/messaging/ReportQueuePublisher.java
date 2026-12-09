package com.aiinterview.v2.report.messaging;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 仅当 ai.mq.enabled=true 时装配；把自动生成任务投递到 report.generate。
 */
@Component
@ConditionalOnProperty(name = "ai.mq.enabled", havingValue = "true")
public class ReportQueuePublisher {

    private final RabbitTemplate rabbitTemplate;
    private final ObjectMapper objectMapper;
    private final String exchange;
    private final String routingKey;

    public ReportQueuePublisher(RabbitTemplate rabbitTemplate, ObjectMapper objectMapper,
                                @Value("${ai.mq.exchange:ai.events}") String exchange,
                                @Value("${ai.mq.report-queue:report.generate}") String routingKey) {
        this.rabbitTemplate = rabbitTemplate;
        this.objectMapper = objectMapper;
        this.exchange = exchange;
        this.routingKey = routingKey;
    }

    public void publish(ReportJob job) {
        try {
            rabbitTemplate.convertAndSend(exchange, routingKey, objectMapper.writeValueAsString(job));
        } catch (Exception e) {
            throw new IllegalStateException("报告任务投递失败: " + e.getMessage(), e);
        }
    }
}
