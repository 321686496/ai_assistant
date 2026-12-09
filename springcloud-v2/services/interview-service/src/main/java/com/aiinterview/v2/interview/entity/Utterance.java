package com.aiinterview.v2.interview.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * 转写片段：speaker 取值 unknown / interviewer / me。
 */
@Entity
@Table(name = "utterances")
public class Utterance {

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "interview_id", nullable = false, length = 36)
    private String interviewId;

    @Column(nullable = false)
    private int seq;

    @Column(nullable = false, length = 16)
    private String speaker = "unknown";

    @Column(nullable = false, columnDefinition = "text")
    private String text = "";

    @Column(name = "start_ms", nullable = false)
    private int startMs;

    @Column(name = "end_ms", nullable = false)
    private int endMs;

    protected Utterance() {
    }

    public Utterance(String id, String interviewId, int seq, String speaker, String text, int startMs, int endMs) {
        this.id = id;
        this.interviewId = interviewId;
        this.seq = seq;
        this.speaker = speaker == null ? "unknown" : speaker;
        this.text = text == null ? "" : text;
        this.startMs = startMs;
        this.endMs = endMs;
    }

    public void changeSpeaker(String speaker) {
        this.speaker = speaker;
    }

    public String getId() {
        return id;
    }

    public String getInterviewId() {
        return interviewId;
    }

    public int getSeq() {
        return seq;
    }

    public String getSpeaker() {
        return speaker;
    }

    public String getText() {
        return text;
    }

    public int getStartMs() {
        return startMs;
    }

    public int getEndMs() {
        return endMs;
    }
}
