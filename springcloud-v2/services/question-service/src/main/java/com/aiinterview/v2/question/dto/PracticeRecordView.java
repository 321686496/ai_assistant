package com.aiinterview.v2.question.dto;

import com.aiinterview.v2.question.entity.PracticeRecord;
import com.aiinterview.v2.question.entity.Question;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * 作答记录视图（含题面）。题库题取 Question 实体；AI 题从 generatedQuestionJson 宽容提取；
 * referenceAnswer 仅在已作答时下发（未作答为 null，防泄题）；generatedQuestion 为 AI 原始题 JSON（溯源展示）。
 */
public record PracticeRecordView(String id, String sessionId, String questionId, JsonNode generatedQuestion,
                                 String title, String content, String type, String difficulty, List<String> tags,
                                 String referenceAnswer, String userAnswer, String selfRating, JsonNode aiFeedback,
                                 boolean answered, Instant answeredAt, boolean adopted) {

    public static PracticeRecordView of(PracticeRecord record, Question question, ObjectMapper mapper) {
        JsonNode generated = null;
        if (record.getGeneratedQuestionJson() != null) {
            try {
                generated = mapper.readTree(record.getGeneratedQuestionJson());
            } catch (Exception ignored) {
                generated = null;
            }
        }
        boolean answered = record.isAnswered();
        String title;
        String content;
        String type;
        String difficulty;
        List<String> tags;
        String referenceAnswer = null;
        if (question != null) {
            title = question.getTitle();
            content = question.getContent();
            type = question.getType().name();
            difficulty = question.getDifficulty().name();
            tags = question.tagList();
            if (answered) {
                referenceAnswer = question.getReferenceAnswer();
            }
        } else if (generated != null && generated.isObject()) {
            title = textOr(generated, "title", "");
            content = textOr(generated, "content", "");
            type = textOr(generated, "type", "CONCEPT");
            difficulty = textOr(generated, "difficulty", "MEDIUM");
            tags = stringList(generated.path("tags"));
            if (answered) {
                referenceAnswer = textOr(generated, "referenceAnswer", null);
            }
        } else {
            title = "题目已删除";
            content = "";
            type = "CONCEPT";
            difficulty = "MEDIUM";
            tags = List.of();
        }
        JsonNode aiFeedback = null;
        if (record.getAiFeedbackJson() != null) {
            try {
                aiFeedback = mapper.readTree(record.getAiFeedbackJson());
            } catch (Exception ignored) {
                aiFeedback = null;
            }
        }
        return new PracticeRecordView(record.getId(), record.getSessionId(), record.getQuestionId(), generated,
                title, content, type, difficulty, tags, referenceAnswer, record.getUserAnswer(),
                record.getSelfRating() == null ? null : record.getSelfRating().name(),
                aiFeedback, answered, record.getAnsweredAt(), record.isAdopted());
    }

    static String textOr(JsonNode node, String field, String fallback) {
        JsonNode value = node.path(field);
        return value.isTextual() && !value.asText().isBlank() ? value.asText() : fallback;
    }

    /** 宽容提取 JSON 数组中的非空字符串（服务层组装 AI 题标签复用）。 */
    public static List<String> stringList(JsonNode array) {
        List<String> result = new ArrayList<>();
        if (array.isArray()) {
            array.forEach(item -> {
                if (item.isTextual() && !item.asText().isBlank()) {
                    result.add(item.asText());
                }
            });
        }
        return result;
    }
}
