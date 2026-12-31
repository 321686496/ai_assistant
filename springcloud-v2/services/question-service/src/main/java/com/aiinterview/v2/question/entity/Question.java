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
 * 题库题目。仅 PUBLISHED 会被推荐与刷题会话使用；tags 以 JSON 数组字符串存储（如 ["Java","并发"]）。
 * AI 生成的题不进本表，用户采纳入库（adopt 工厂）后以 AI_ADOPTED 来源落地。
 */
@Entity
@Table(name = "questions")
public class Question {

    private static final ObjectMapper TAGS_MAPPER = new ObjectMapper();

    @Id
    @Column(length = 36)
    private String id;

    @Column(nullable = false)
    private String title;

    @Column(nullable = false, columnDefinition = "text")
    private String content = "";

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private QuestionType type = QuestionType.CONCEPT;

    @Column(nullable = false, length = 64)
    private String category = "";

    @Column(name = "category_id", length = 36)
    private String categoryId;

    public String getCategoryId() {
        return categoryId;
    }

    public void assignCategory(String categoryId, String categoryName) {
        this.categoryId = categoryId;
        this.category = categoryName;
        this.updatedAt = Instant.now();
    }

    public void markAiAdopted() {
        this.source = QuestionSource.AI_ADOPTED;
    }

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Difficulty difficulty = Difficulty.MEDIUM;

    @Column(nullable = false, columnDefinition = "text")
    private String tags = "[]";

    @Column(name = "reference_answer", nullable = false, columnDefinition = "text")
    private String referenceAnswer = "";

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private QuestionSource source = QuestionSource.MANUAL;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private QuestionStatus status = QuestionStatus.DRAFT;

    @Column(name = "published_at")
    private Instant publishedAt;

    @Column(name = "created_by", nullable = false, length = 36)
    private String createdBy = "";

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(nullable = false)
    private long version;

    protected Question() {
    }

    public static Question create(String id, String createdBy, String title, String content,
                                  QuestionType type, String category, Difficulty difficulty,
                                  List<String> tags, String referenceAnswer, QuestionStatus status) {
        Question question = new Question();
        Instant now = Instant.now();
        question.id = id;
        question.createdBy = createdBy == null ? "" : createdBy;
        question.title = title;
        question.content = content == null ? "" : content;
        question.type = type == null ? QuestionType.CONCEPT : type;
        question.category = category == null ? "" : category.trim();
        question.difficulty = difficulty == null ? Difficulty.MEDIUM : difficulty;
        question.referenceAnswer = referenceAnswer == null ? "" : referenceAnswer;
        question.status = status == null ? QuestionStatus.DRAFT : status;
        question.createdAt = now;
        question.updatedAt = now;
        question.applyTags(tags);
        if (question.status == QuestionStatus.PUBLISHED) {
            question.publishedAt = now;
        }
        return question;
    }

    /** AI 采纳入库：source=AI_ADOPTED，直接 PUBLISHED 使其可被推荐刷到；分类与难度由后台编辑完善。 */
    public static Question adopt(String id, String userId, String title, String content,
                                 QuestionType type, List<String> tags, String referenceAnswer) {
        Question question = create(id, userId, title, content, type, "", Difficulty.MEDIUM,
                tags, referenceAnswer, QuestionStatus.PUBLISHED);
        question.source = QuestionSource.AI_ADOPTED;
        return question;
    }

    public void update(String title, String content, QuestionType type, String category,
                       Difficulty difficulty, List<String> tags, String referenceAnswer) {
        if (title != null && !title.isBlank()) {
            this.title = title.trim();
        }
        if (content != null) {
            this.content = content;
        }
        if (type != null) {
            this.type = type;
        }
        if (category != null) {
            this.category = category.trim();
        }
        if (difficulty != null) {
            this.difficulty = difficulty;
        }
        if (tags != null) {
            applyTags(tags);
        }
        if (referenceAnswer != null) {
            this.referenceAnswer = referenceAnswer;
        }
        this.updatedAt = Instant.now();
    }

    /** 发布幂等：首次发布记录 publishedAt，供全局热门兜底排序。 */
    public void publish() {
        this.status = QuestionStatus.PUBLISHED;
        if (this.publishedAt == null) {
            this.publishedAt = Instant.now();
        }
        this.updatedAt = Instant.now();
    }

    public void disable() {
        this.status = QuestionStatus.DISABLED;
        this.updatedAt = Instant.now();
    }

    public void applyTags(List<String> tagList) {
        try {
            this.tags = TAGS_MAPPER.writeValueAsString(tagList == null ? List.of() : tagList);
        } catch (Exception e) {
            this.tags = "[]";
        }
    }

    public List<String> tagList() {
        try {
            JsonNode node = TAGS_MAPPER.readTree(tags == null || tags.isBlank() ? "[]" : tags);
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

    public String getTitle() {
        return title;
    }

    public String getContent() {
        return content;
    }

    public QuestionType getType() {
        return type;
    }

    public String getCategory() {
        return category;
    }

    public Difficulty getDifficulty() {
        return difficulty;
    }

    public String getReferenceAnswer() {
        return referenceAnswer;
    }

    public QuestionSource getSource() {
        return source;
    }

    public QuestionStatus getStatus() {
        return status;
    }

    public Instant getPublishedAt() {
        return publishedAt;
    }

    public String getCreatedBy() {
        return createdBy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
