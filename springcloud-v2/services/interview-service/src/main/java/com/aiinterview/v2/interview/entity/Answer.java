package com.aiinterview.v2.interview.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * 实时参考回答记录。questionRefs / ragRefs 以 JSON 文本保存。
 */
@Entity
@Table(name = "answers")
public class Answer {

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "interview_id", nullable = false, length = 36)
    private String interviewId;

    @Column(name = "question_refs", nullable = false, columnDefinition = "text")
    private String questionRefs = "[]";

    @Column(name = "question_text", nullable = false, columnDefinition = "text")
    private String questionText = "";

    @Column(name = "answer_text", nullable = false, columnDefinition = "text")
    private String answerText = "";

    @Column(name = "rag_refs", nullable = false, columnDefinition = "text")
    private String ragRefs = "[]";

    @Column(name = "latency_ms", nullable = false)
    private int latencyMs;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    protected Answer() {
    }

    public Answer(String id, String interviewId, String questionRefs, String questionText,
                  String answerText, String ragRefs, int latencyMs, Instant createdAt) {
        this.id = id;
        this.interviewId = interviewId;
        this.questionRefs = questionRefs == null ? "[]" : questionRefs;
        this.questionText = questionText == null ? "" : questionText;
        this.answerText = answerText == null ? "" : answerText;
        this.ragRefs = ragRefs == null ? "[]" : ragRefs;
        this.latencyMs = latencyMs;
        this.createdAt = createdAt == null ? Instant.now() : createdAt;
    }

    public String getId() {
        return id;
    }

    public String getInterviewId() {
        return interviewId;
    }

    public String getQuestionRefs() {
        return questionRefs;
    }

    public String getQuestionText() {
        return questionText;
    }

    public String getAnswerText() {
        return answerText;
    }

    public String getRagRefs() {
        return ragRefs;
    }

    public int getLatencyMs() {
        return latencyMs;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
