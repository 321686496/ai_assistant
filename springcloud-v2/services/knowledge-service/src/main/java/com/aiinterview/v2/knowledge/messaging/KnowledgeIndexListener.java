package com.aiinterview.v2.knowledge.messaging;

import com.aiinterview.v2.knowledge.service.KnowledgeService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 异步索引消费者：把 embedding 生成从上传请求中剥离。
 */
@Component
@ConditionalOnProperty(name = "ai.mq.enabled", havingValue = "true")
public class KnowledgeIndexListener {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeIndexListener.class);

    private final KnowledgeService knowledgeService;
    private final ObjectMapper objectMapper;

    public KnowledgeIndexListener(KnowledgeService knowledgeService, ObjectMapper objectMapper) {
        this.knowledgeService = knowledgeService;
        this.objectMapper = objectMapper;
    }

    @RabbitListener(queues = "${ai.mq.knowledge-queue:knowledge.index}")
    public void onMessage(String payload) {
        try {
            KnowledgeJob job = objectMapper.readValue(payload, KnowledgeJob.class);
            log.info("消费知识库索引任务 documentId={}", job.documentId());
            knowledgeService.indexDocument(job.documentId());
        } catch (Exception e) {
            log.warn("知识库索引任务处理失败: {}", e.getMessage());
        }
    }
}
