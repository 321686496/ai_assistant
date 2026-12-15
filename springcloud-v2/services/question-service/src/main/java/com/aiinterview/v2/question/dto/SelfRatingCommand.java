package com.aiinterview.v2.question.dto;

import jakarta.validation.constraints.NotBlank;

/** 自评命令：MASTERED / FUZZY / FAILED 之一（非法值由 Service 转 400 INVALID_SELF_RATING）。 */
public record SelfRatingCommand(@NotBlank(message = "selfRating 不能为空") String selfRating) {
}
