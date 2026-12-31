package com.aiinterview.v2.question.dto;

import com.aiinterview.v2.question.entity.Question;

import java.time.Instant;
import java.util.List;

/**
 * 题目视图。referenceAnswer 仅在 includeReferenceAnswer=true（管理端）或已作答 record 组装时非 null，
 * 防止刷题页面在作答前泄题；type/difficulty/source/status 为枚举名（JSON 中出现的值见 Produces 第 4 节）。
 */
public record QuestionView(String id, String title, String content, String type, String category,
                           String difficulty, List<String> tags, String referenceAnswer,
                           String source, String status, Instant createdAt, Instant updatedAt, String categoryId) {

    public static QuestionView from(Question question, boolean includeReferenceAnswer) {
        return new QuestionView(
                question.getId(),
                question.getTitle(),
                question.getContent(),
                question.getType().name(),
                question.getCategory(),
                question.getDifficulty().name(),
                question.tagList(),
                includeReferenceAnswer ? question.getReferenceAnswer() : null,
                question.getSource().name(),
                question.getStatus().name(),
                question.getCreatedAt(),
                question.getUpdatedAt(), question.getCategoryId());
    }
}
