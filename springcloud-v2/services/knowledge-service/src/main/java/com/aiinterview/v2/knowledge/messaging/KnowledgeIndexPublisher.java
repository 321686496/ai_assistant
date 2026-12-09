package com.aiinterview.v2.knowledge.messaging;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 仅当 ai.mq.enabled=true 时装配；把向量索引任务投递到 knowledge.index。
 */
@Component
@ConditionalOnProperty(name = "ai.mq.enabled", havingValue = "true")
public class KnowledgeIndexPublisher {

    private final RabbitTemplate rabbitTemplate;
    private final ObjectMapper objectMapper;
    private final String exchange;
    private final String routingKey;

    public KnowledgeIndexPublisher(RabbitTemplate rabbitTemplate, ObjectMapper objectMapper,
                                   @Value("${ai.mq.exchange:ai.events}") String exchange,
                                   @Value("${ai.mq.knowledge-queue:knowledge.index}") String routingKey) {
        this.rabbitTemplate = rabbitTemplate;
        this.objectMapper = objectMapper;
        this.exchange = exchange;
        this.routingKey = routingKey;
    }

    public void publish(KnowledgeJob job) {
        try {
            rabbitTemplate.convertAndSend(exchange, routingKey, objectMapper.writeValueAsString(job));
        } catch (Exception e) {
            throw new IllegalStateException("索引任务投递失败: " + e.getMessage(), e);
        }
    }
}
