package com.aiinterview.v2.question.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;

/**
 * 单题作答记录，会话创建时按题预创建：题库题挂 questionId、AI 题挂 generatedQuestionJson（原始题 JSON）。
 * AI 批改产出存 aiFeedbackJson（可空，失败不阻塞作答落库）；采纳回写 questionId 后即为"已采纳"标记。
 */
@Entity
@Table(name = "practice_records")
public class PracticeRecord {

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "session_id", nullable = false, length = 36)
    private String sessionId;

    @Column(name = "question_id", length = 36)
    private String questionId;

    @Column(name = "generated_question_json", columnDefinition = "text")
    private String generatedQuestionJson;

    @Column(name = "user_answer", nullable = false, columnDefinition = "text")
    private String userAnswer = "";

    @Enumerated(EnumType.STRING)
    @Column(name = "self_rating", length = 16)
    private SelfRating selfRating;

    @Column(name = "ai_feedback_json", columnDefinition = "text")
    private String aiFeedbackJson;

    @Column(name = "answered_at")
    private Instant answeredAt;

    @Column(name = "grading_status", length = 16)
    private String gradingStatus;

    @Column(name = "grading_lease_until")
    private Instant gradingLeaseUntil;

    @Column(name = "question_order")
    private Integer questionOrder;

    @Column(name = "question_snapshot_json", columnDefinition = "text")
    private String questionSnapshotJson;

    @Version
    @Column(nullable = false)
    private long version;

    protected PracticeRecord() {
    }

    public static PracticeRecord forBankQuestion(String id, String sessionId, String questionId) {
        PracticeRecord record = new PracticeRecord();
        record.id = id;
        record.sessionId = sessionId;
        record.questionId = questionId;
        return record;
    }

    public static PracticeRecord forGeneratedQuestion(String id, String sessionId, String questionJson) {
        PracticeRecord record = new PracticeRecord();
        record.id = id;
        record.sessionId = sessionId;
        record.generatedQuestionJson = questionJson == null || questionJson.isBlank() ? null : questionJson;
        return record;
    }

    /** 作答只允许一次（重复提交由 Service 层以 409 RECORD_ANSWERED 拦截，此处为最后防线）。 */
    public void answer(String userAnswer) {
        if (isAnswered()) {
            return;
        }
        this.userAnswer = userAnswer == null ? "" : userAnswer;
        this.answeredAt = Instant.now();
    }

    public void attachFeedback(String feedbackJson) {
        this.aiFeedbackJson = feedbackJson;
    }

    public void applySelfRating(SelfRating rating) {
        this.selfRating = rating;
    }

    /** 采纳回写：AI 题 record 持有 questionId 即已采纳（幂等标记）。 */
    public void markAdopted(String questionId) {
        this.questionId = questionId;
    }

    public boolean isAnswered() {
        return userAnswer != null && !userAnswer.isBlank();
    }

    /** AI 题 + 已回写题库 id = 已采纳。 */
    public boolean isAdopted() {
        return generatedQuestionJson != null && questionId != null;
    }

    public String getId() {
        return id;
    }

    public String getSessionId() {
        return sessionId;
    }

    public String getQuestionId() {
        return questionId;
    }

    public String getGeneratedQuestionJson() {
        return generatedQuestionJson;
    }

    public String getUserAnswer() {
        return userAnswer;
    }

    public SelfRating getSelfRating() {
        return selfRating;
    }

    public String getAiFeedbackJson() {
        return aiFeedbackJson;
    }

    public void setQuestionOrder(int questionOrder) {
        this.questionOrder = questionOrder;
    }

    public Integer getQuestionOrder() {
        return questionOrder;
    }

    public void snapshotQuestion(String questionJson) {
        this.questionSnapshotJson = questionJson;
    }

    public String getQuestionSnapshotJson() {
        return questionSnapshotJson;
    }

    public String getGradingStatus() {
        return gradingStatus;
    }

    public void deferGrading() {
        this.gradingStatus = "DEFERRED";
    }

    public void queueGrading() {
        this.gradingStatus = "QUEUED";
        this.gradingLeaseUntil = null;
    }

    public Instant getAnsweredAt() {
        return answeredAt;
    }
}
