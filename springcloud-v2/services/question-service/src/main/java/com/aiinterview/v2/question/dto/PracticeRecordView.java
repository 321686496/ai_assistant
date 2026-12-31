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
                                 boolean answered, Instant answeredAt, boolean adopted, String gradingStatus) {

    public static PracticeRecordView of(PracticeRecord record, Question question, ObjectMapper mapper) {
        return of(record, question, mapper, record.isAnswered());
    }

    public static PracticeRecordView of(PracticeRecord record, Question question, ObjectMapper mapper, boolean reveal) {
        JsonNode generated = readJson(record.getGeneratedQuestionJson(), mapper);
        JsonNode snapshot = generated != null ? generated : readJson(record.getQuestionSnapshotJson(), mapper);
        if (snapshot != null && snapshot.isObject()) question = null;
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
            if (reveal) referenceAnswer = question.getReferenceAnswer();
        } else if (snapshot != null && snapshot.isObject()) {
            title = textOr(snapshot, "title", "");
            content = textOr(snapshot, "content", "");
            type = textOr(snapshot, "type", "CONCEPT");
            difficulty = textOr(snapshot, "difficulty", "MEDIUM");
            tags = stringList(snapshot.path("tags"));
            if (reveal) referenceAnswer = textOr(snapshot, "referenceAnswer", null);
        } else {
            title = "题目已删除";
            content = "";
            type = "CONCEPT";
            difficulty = "MEDIUM";
            tags = List.of();
        }
        JsonNode feedback = readJson(record.getAiFeedbackJson(), mapper);
        boolean graded = feedback != null && feedback.isObject() && feedback.path("score").isNumber();
        String gradingStatus = record.getGradingStatus();
        if (gradingStatus == null) gradingStatus = !answered ? "UNANSWERED" : graded ? "GRADED" : "NOT_GRADED";
        JsonNode publicGenerated = generated == null ? null : mapper.createObjectNode()
                .put("title", title).put("content", content).put("type", type).put("difficulty", difficulty)
                .set("tags", mapper.valueToTree(tags));
        return new PracticeRecordView(record.getId(), record.getSessionId(), record.getQuestionId(), publicGenerated,
                title, content, type, difficulty, tags, referenceAnswer, record.getUserAnswer(),
                record.getSelfRating() == null ? null : record.getSelfRating().name(),
                reveal && graded ? feedback : null, answered, record.getAnsweredAt(), record.isAdopted(), gradingStatus);
    }

    private static JsonNode readJson(String json, ObjectMapper mapper) {
        if (json == null) return null;
        try {
            return mapper.readTree(json);
        } catch (Exception ignored) {
            return null;
        }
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
