package com.aiinterview.v2.user.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

public record DebitRequest(
        @NotBlank @Size(max = 96) String operationId,
        @PositiveOrZero int minutes,
        @PositiveOrZero int credits,
        @Size(max = 255) String note) {
}
