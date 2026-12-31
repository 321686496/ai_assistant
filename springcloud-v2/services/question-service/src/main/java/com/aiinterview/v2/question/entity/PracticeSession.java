package com.aiinterview.v2.question.entity;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * 一次刷题会话。source=BANK_RECOMMEND/MANUAL 由用户端点创建（预创建题库题 record），
 * source=AI_GENERATED 仅由 /questions/ai-generate 创建（预创建 AI 题 record，题目存 PracticeRecord）。
 * contextJson 为溯源对象（positionId/resumeId/requestId/count/types 等实际传入项）。
 */
@Entity
@Table(name = "practice_sessions")
public class PracticeSession {

    private static final ObjectMapper IDS_MAPPER = new ObjectMapper();

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "user_id", nullable = false, length = 36)
    private String userId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private PracticeSource source = PracticeSource.BANK_RECOMMEND;

    @Enumerated(EnumType.STRING)
    @Column(name = "grading_mode", nullable = false, length = 16)
    private GradingMode gradingMode = GradingMode.IMMEDIATE;

    @Column(name = "context_json", columnDefinition = "text")
    private String contextJson;

    @Column(name = "question_ids", nullable = false, columnDefinition = "text")
    private String questionIds = "[]";

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private PracticeSessionStatus status = PracticeSessionStatus.ONGOING;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "finished_at")
    private Instant finishedAt;

    @Version
    @Column(nullable = false)
    private long version;

    protected PracticeSession() {
    }

    public static PracticeSession create(String id, String userId, PracticeSource source,
                                         String contextJson, List<String> questionIds) {
        return create(id, userId, source, contextJson, questionIds, GradingMode.IMMEDIATE);
    }

    public static PracticeSession create(String id, String userId, PracticeSource source,
                                         String contextJson, List<String> questionIds, GradingMode gradingMode) {
        PracticeSession session = new PracticeSession();
        session.gradingMode = GradingMode.orDefault(gradingMode);
        session.id = id;
        session.userId = userId;
        session.source = source == null ? PracticeSource.BANK_RECOMMEND : source;
        session.contextJson = contextJson == null || contextJson.isBlank() ? null : contextJson;
        session.createdAt = Instant.now();
        session.applyQuestionIds(questionIds);
        return session;
    }

    /** 结束幂等：已 FINISHED 再调用不变更 finishedAt。 */
    public void finish() {
        if (this.status == PracticeSessionStatus.FINISHED) {
            return;
        }
        this.status = PracticeSessionStatus.FINISHED;
        this.finishedAt = Instant.now();
    }

    public boolean isOngoing() {
        return this.status == PracticeSessionStatus.ONGOING;
    }

    public void applyQuestionIds(List<String> ids) {
        try {
            this.questionIds = IDS_MAPPER.writeValueAsString(ids == null ? List.of() : ids);
        } catch (Exception e) {
            this.questionIds = "[]";
        }
    }

    public List<String> questionIdList() {
        try {
            JsonNode node = IDS_MAPPER.readTree(questionIds == null || questionIds.isBlank() ? "[]" : questionIds);
            List<String> result = new ArrayList<>();
            if (node.isArray()) {
                node.forEach(item -> result.add(item.asText("")));
            }
            return result.stream().filter(t -> !t.isBlank()).toList();
        } catch (Exception e) {
            return List.of();
        }
    }

    public String getId() {
        return id;
    }

    public String getUserId() {
        return userId;
    }

    public PracticeSource getSource() {
        return source;
    }

    public GradingMode getGradingMode() {
        return gradingMode;
    }

    public String getContextJson() {
        return contextJson;
    }

    public PracticeSessionStatus getStatus() {
        return status;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getFinishedAt() {
        return finishedAt;
    }
}
