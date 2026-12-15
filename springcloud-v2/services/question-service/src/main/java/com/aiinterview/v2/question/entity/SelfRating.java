package com.aiinterview.v2.question.entity;

/** 用户自评：MASTERED 掌握 / FUZZY 模糊 / FAILED 失败（后两者进错题本）。 */
public enum SelfRating {
    MASTERED, FUZZY, FAILED;

    /** 严格解析：非法值返回 null，由 Service 层转 400 INVALID_SELF_RATING。 */
    public static SelfRating parse(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
