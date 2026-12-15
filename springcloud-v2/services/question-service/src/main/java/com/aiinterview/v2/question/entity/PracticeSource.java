package com.aiinterview.v2.question.entity;

/** 刷题会话来源。AI_GENERATED 只能由 /questions/ai-generate 创建。 */
public enum PracticeSource {
    BANK_RECOMMEND, AI_GENERATED, MANUAL;

    public static PracticeSource parseOrDefault(String value, PracticeSource fallback) {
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
