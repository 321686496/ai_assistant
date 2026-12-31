package com.aiinterview.v2.question.service;

import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.common.feign.client.AiQuestionsClient;
import com.aiinterview.v2.common.feign.client.AiQuestionsClient.FeedbackCommand;
import com.aiinterview.v2.question.repository.PracticeRecordRepository;
import com.aiinterview.v2.question.repository.PracticeSessionRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;

/** 数据库队列在提交事务后可见；短事务认领/回写，不在模型调用期间持有连接或行锁。 */
@Component
public class PracticeGradingWorker {
    private static final Logger log = LoggerFactory.getLogger(PracticeGradingWorker.class);
    private static final int CONCURRENCY = 3;
    private final Semaphore slots = new Semaphore(CONCURRENCY);
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final PracticeRecordRepository records;
    private final PracticeSessionRepository sessions;
    private final QuestionAiGateway gateway;
    private final AiQuestionsClient ai;
    private final ObjectMapper mapper;

    public PracticeGradingWorker(PracticeRecordRepository records, PracticeSessionRepository sessions,
                                 QuestionAiGateway gateway, AiQuestionsClient ai, ObjectMapper mapper) {
        this.records = records;
        this.sessions = sessions;
        this.gateway = gateway;
        this.ai = ai;
        this.mapper = mapper;
    }

    @Scheduled(fixedDelayString = "${questions.grading.poll-ms:1000}")
    public void poll() {
        int available = slots.availablePermits();
        if (available == 0) return;
        for (String id : records.findClaimableGrading(Instant.now(), PageRequest.of(0, available))) {
            if (!slots.tryAcquire()) return;
            try {
                executor.execute(() -> {
                    try {
                        grade(id);
                    } catch (Exception e) {
                        log.warn("Unable to process practice grade for record {}", id, e);
                    } finally {
                        slots.release();
                    }
                });
            } catch (RuntimeException e) {
                slots.release();
                throw e;
            }
        }
    }

    void grade(String id) {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        // 大于 AI Feign 超时；进程中断时，其他实例可在租约到期后重新处理。
        Instant lease = now.plusSeconds(300);
        if (records.claimGrading(id, now, lease) == 0) return;
        String feedback = null;
        try {
            var record = records.findById(id).orElseThrow();
            var session = sessions.findById(record.getSessionId()).orElseThrow();
            String questionJson = record.getGeneratedQuestionJson() != null
                    ? record.getGeneratedQuestionJson() : record.getQuestionSnapshotJson();
            JsonNode question = mapper.readTree(questionJson);
            var result = gateway.call(session.getUserId(), null, "feedback", id, "作答批改", () -> {
                var response = ai.feedback(new FeedbackCommand(session.getUserId(), id, question,
                        question.path("type").asText(null), record.getUserAnswer(),
                        question.path("referenceAnswer").asText(null)));
                if (response == null || !response.success() || response.data() == null) {
                    throw BusinessException.badRequest("AI_UNAVAILABLE", "AI 服务暂不可用");
                }
                return response.data();
            });
            JsonNode value = result.payload() == null ? null : result.payload().path("feedback");
            if (result.generated() && value != null && value.isObject() && value.path("score").isNumber()) {
                feedback = value.toString();
            }
        } catch (Exception e) {
            log.warn("Unable to obtain feedback for practice record {}", id, e);
        }
        records.completeGrading(id, lease, feedback == null ? "FAILED" : "GRADED", feedback);
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }
}
