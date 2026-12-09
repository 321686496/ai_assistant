package com.aiinterview.v2.interview.client;

import com.aiinterview.v2.common.api.ApiResponse;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;

/**
 * AI 服务内部接口：问题判定、参考回答、语音转写。
 */
@FeignClient(name = "ai-service", path = "/internal/ai")
public interface AiClient {

    @PostMapping("/judge")
    ApiResponse<JudgeResult> judge(@RequestBody JudgeCommand command);

    @PostMapping("/answer")
    ApiResponse<AnswerResult> answer(@RequestBody AnswerCommand command);

    @PostMapping(value = "/asr/transcribe", consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    ApiResponse<AsrResult> transcribe(@RequestBody byte[] wav, @RequestParam("sampleRate") int sampleRate);

    record JudgeCommand(String transcript) {
    }

    record JudgeResult(boolean question, String questionText) {
    }

    record AnswerCommand(String question, String ragContext, int maxChars) {
    }

    record AnswerResult(String answer, List<JsonNode> ragRefs) {
    }

    record AsrResult(String text, int durationMs) {
    }
}
