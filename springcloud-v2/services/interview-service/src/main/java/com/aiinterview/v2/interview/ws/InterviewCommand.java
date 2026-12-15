package com.aiinterview.v2.interview.ws;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * 面试 WebSocket 上行控制消息。
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record InterviewCommand(
        String type,
        String title,
        @JsonProperty("scenario_id") String scenarioId,
        @JsonProperty("interview_id") String interviewId,
        @JsonProperty("last_utterance_seq") Integer lastUtteranceSeq,
        @JsonProperty("utterance_ids") List<String> utteranceIds,
        @JsonProperty("application_id") String applicationId,
        @JsonProperty("round_id") String roundId,
        String speaker) {

    public String typeOrUnknown() {
        return type == null ? "unknown" : type.trim().toLowerCase();
    }
}
