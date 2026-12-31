package com.aiinterview.v2.user.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

public record GrantRequest(
        @NotBlank @Size(max = 36) String userId,
        @NotBlank @Size(max = 32) String plan,
        Integer durationDays,
        @PositiveOrZero int minutes,
        @PositiveOrZero int credits,
        @PositiveOrZero int resumeParseCredits,
        @NotBlank @Size(max = 96) String refId) {
}
