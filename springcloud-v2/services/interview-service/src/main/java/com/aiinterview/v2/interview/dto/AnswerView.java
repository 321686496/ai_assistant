package com.aiinterview.v2.interview.dto;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;

public record AnswerView(String id, JsonNode questionRefs, String questionText, String answerText,
                         JsonNode ragRefs, int latencyMs, Instant createdAt) {
}
