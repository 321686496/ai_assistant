package com.aiinterview.v2.question.entity;

/** 难度。AI 输出非法值时按 parseOrDefault 宽容归一为 MEDIUM。 */
public enum Difficulty {
    EASY, MEDIUM, HARD;

    public static Difficulty parseOrDefault(String value, Difficulty fallback) {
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
