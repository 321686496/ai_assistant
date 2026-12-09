package com.aiinterview.v2.interview.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;

/**
 * 一场面试会话。状态：LIVE / FINISHED / FAILED。
 */
@Entity
@Table(name = "interviews")
public class Interview {

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "user_id", nullable = false, length = 36)
    private String userId;

    @Column(nullable = false, length = 255)
    private String title = "";

    @Column(nullable = false, length = 16)
    private String status = "LIVE";

    @Column(name = "scenario_id", nullable = false, length = 32)
    private String scenarioId = "";

    @Column(name = "started_at", nullable = false)
    private Instant startedAt = Instant.now();

    @Column(name = "ended_at")
    private Instant endedAt;

    @Column(name = "duration_sec", nullable = false)
    private double durationSec;

    @Column(name = "audio_path", nullable = false, length = 512)
    private String audioPath = "";

    @Column(name = "audio_bytes", nullable = false)
    private long audioBytes;

    @Column(name = "minutes_billed", nullable = false)
    private int minutesBilled;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Version
    @Column(nullable = false)
    private long version;

    protected Interview() {
    }

    public static Interview start(String id, String userId, String title, String scenarioId) {
        Interview interview = new Interview();
        Instant now = Instant.now();
        interview.id = id;
        interview.userId = userId;
        interview.title = title == null ? "" : title;
        interview.scenarioId = scenarioId == null ? "" : scenarioId;
        interview.status = "LIVE";
        interview.startedAt = now;
        interview.createdAt = now;
        return interview;
    }

    public void rename(String title) {
        this.title = title == null ? "" : title;
    }

    public void finish(String status, Instant endedAt, double durationSec, long audioBytes) {
        if ("FINISHED".equals(this.status) || "FAILED".equals(this.status)) {
            return;
        }
        this.status = status;
        this.endedAt = endedAt;
        this.durationSec = Math.max(0, durationSec);
        this.audioBytes = Math.max(0, audioBytes);
        this.minutesBilled = (int) Math.max(1, Math.ceil(this.durationSec / 60d));
    }

    public boolean isFinished() {
        return "FINISHED".equals(status);
    }

    public String getId() {
        return id;
    }

    public String getUserId() {
        return userId;
    }

    public String getTitle() {
        return title;
    }

    public String getStatus() {
        return status;
    }

    public String getScenarioId() {
        return scenarioId;
    }

    public Instant getStartedAt() {
        return startedAt;
    }

    public Instant getEndedAt() {
        return endedAt;
    }

    public double getDurationSec() {
        return durationSec;
    }

    public String getAudioPath() {
        return audioPath;
    }

    public void setAudioPath(String audioPath) {
        this.audioPath = audioPath == null ? "" : audioPath;
    }

    public long getAudioBytes() {
        return audioBytes;
    }

    public int getMinutesBilled() {
        return minutesBilled;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
