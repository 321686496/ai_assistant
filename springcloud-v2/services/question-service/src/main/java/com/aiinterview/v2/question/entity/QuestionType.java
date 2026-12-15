package com.aiinterview.v2.question.entity;

/** 题目类型。AI 输出非法值时按 parseOrDefault 宽容归一为 CONCEPT。 */
public enum QuestionType {
    CONCEPT, CODING, SYSTEM_DESIGN, PROJECT, BEHAVIOR;

    public static QuestionType parseOrDefault(String value, QuestionType fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        try {
            return valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            return fallback;
        }
    }
}
