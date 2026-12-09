package com.aiinterview.v2.interview.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * 模拟面试场景，questions 为 JSON 数组：[{"q": 题目, "guide": 评分要点}]。
 */
@Entity
@Table(name = "scenarios")
public class Scenario {

    @Id
    @Column(length = 32)
    private String id;

    @Column(nullable = false, length = 128)
    private String title = "";

    @Column(nullable = false, length = 500)
    private String description = "";

    @Column(nullable = false, length = 32)
    private String category = "通用";

    @Column(nullable = false, length = 16)
    private String difficulty = "中等";

    @Column(name = "duration_min", nullable = false)
    private int durationMin = 20;

    @Column(nullable = false, columnDefinition = "text")
    private String questions = "[]";

    @Column(name = "is_active", nullable = false)
    private boolean active = true;

    @Column(name = "sort_order", nullable = false)
    private int sort;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    protected Scenario() {
    }

    public Scenario(String id, String title, String description, String category, String difficulty,
                    int durationMin, String questions, boolean active, int sort) {
        this.id = id;
        this.title = title;
        this.description = description == null ? "" : description;
        this.category = category == null ? "通用" : category;
        this.difficulty = difficulty == null ? "中等" : difficulty;
        this.durationMin = durationMin;
        this.questions = questions == null ? "[]" : questions;
        this.active = active;
        this.sort = sort;
        this.createdAt = Instant.now();
    }

    public void update(String title, String description, String category, String difficulty,
                       int durationMin, String questions, Boolean active, Integer sort) {
        if (title != null) this.title = title;
        if (description != null) this.description = description;
        if (category != null) this.category = category;
        if (difficulty != null) this.difficulty = difficulty;
        if (durationMin > 0) this.durationMin = durationMin;
        if (questions != null) this.questions = questions;
        if (active != null) this.active = active;
        if (sort != null) this.sort = sort;
    }

    public String getId() {
        return id;
    }

    public String getTitle() {
        return title;
    }

    public String getDescription() {
        return description;
    }

    public String getCategory() {
        return category;
    }

    public String getDifficulty() {
        return difficulty;
    }

    public int getDurationMin() {
        return durationMin;
    }

    public String getQuestions() {
        return questions;
    }

    public boolean isActive() {
        return active;
    }

    public int getSort() {
        return sort;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
