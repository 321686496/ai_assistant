package com.aiinterview.v2.report.messaging;

import com.aiinterview.v2.report.service.ReportService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 异步报告消费者：失败会把报告标记为 FAILED 并返还额度，消息本身不再重投避免重复扣费。
 */
@Component
@ConditionalOnProperty(name = "ai.mq.enabled", havingValue = "true")
public class ReportGenerateListener {

    private static final Logger log = LoggerFactory.getLogger(ReportGenerateListener.class);

    private final ReportService reportService;
    private final ObjectMapper objectMapper;

    public ReportGenerateListener(ReportService reportService, ObjectMapper objectMapper) {
        this.reportService = reportService;
        this.objectMapper = objectMapper;
    }

    @RabbitListener(queues = "${ai.mq.report-queue:report.generate}")
    public void onMessage(String payload) {
        try {
            ReportJob job = objectMapper.readValue(payload, ReportJob.class);
            log.info("消费报告生成任务 interviewId={}", job.interviewId());
            reportService.generateSync(job.userId(), job.interviewId(), false);
        } catch (Exception e) {
            log.warn("报告生成任务处理失败: {}", e.getMessage());
        }
    }
}
