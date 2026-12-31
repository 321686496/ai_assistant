package com.aiinterview.v2.question.entity;

public enum GradingMode {
    IMMEDIATE,
    AFTER_FINISH;

    public static GradingMode orDefault(GradingMode mode) {
        return mode == null ? IMMEDIATE : mode;
    }
}
