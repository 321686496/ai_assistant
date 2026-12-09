package com.aiinterview.v2.knowledge.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record SearchRequest(@NotBlank @Size(max = 500) String query,
                            @JsonAlias("top_k") Integer topK) {

    public SearchRequest {
        if (topK == null) {
            topK = 4;
        }
    }
}
