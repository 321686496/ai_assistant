package com.aiinterview.v2.ai.web;

import com.aiinterview.v2.ai.service.AiConfigGroupService;
import com.aiinterview.v2.ai.service.AiGateway;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.error.BusinessException;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 服务间 AI 能力契约，由内部令牌保护（InternalAuthFilter）。
 */
@RestController
@RequestMapping("/internal/ai")
public class InternalAiController {

    private final AiGateway gateway;
    private final AiConfigGroupService configService;

    public InternalAiController(AiGateway gateway, AiConfigGroupService configService) {
        this.gateway = gateway;
        this.configService = configService;
    }

    @PostMapping("/judge")
    public ApiResponse<JudgeResponse> judge(@RequestBody JudgeCommand command) {
        AiGateway.JudgeOutcome outcome = gateway.judge(command.transcript());
        return ApiResponse.ok(new JudgeResponse(outcome.question(), outcome.questionText()));
    }

    @PostMapping("/answer")
    public ApiResponse<AnswerResponse> answer(@RequestBody AnswerCommand command) {
        if (command.question() == null || command.question().isBlank()) {
            throw BusinessException.badRequest("EMPTY_QUESTION", "问题不能为空");
        }
        int maxChars = command.maxChars() == null ? 320 : command.maxChars();
        AiGateway.AnswerOutcome outcome = gateway.answer(command.question(), command.ragContext(), maxChars);
        return ApiResponse.ok(new AnswerResponse(outcome.answer(), outcome.ragRefs()));
    }

    @PostMapping(value = "/asr/transcribe", consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    public ApiResponse<AsrResponse> transcribe(@RequestBody byte[] audio,
                                               @RequestParam(defaultValue = "16000") int sampleRate) {
        AiGateway.AsrOutcome outcome = gateway.transcribe(audio == null ? new byte[0] : audio, sampleRate);
        return ApiResponse.ok(new AsrResponse(outcome.text(), outcome.durationMs()));
    }

    @PostMapping("/embed")
    public ApiResponse<EmbedResponse> embed(@RequestBody EmbedCommand command) {
        List<String> texts = command.texts() == null ? List.of() : command.texts();
        return ApiResponse.ok(new EmbedResponse(gateway.embed(texts)));
    }

    @PostMapping("/chat")
    public ApiResponse<ChatResponse> chat(@RequestBody ChatCommand command) {
        if (command.user() == null || command.user().isBlank()) {
            throw BusinessException.badRequest("EMPTY_PROMPT", "提示词不能为空");
        }
        try {
            String content = gateway.chat(
                    command.system() == null ? "" : command.system(),
                    command.user(),
                    command.jsonMode(),
                    command.maxTokens() == null ? 1024 : command.maxTokens(),
                    command.temperature() == null ? 0.3 : command.temperature(),
                    command.model());
            return ApiResponse.ok(new ChatResponse(content));
        } catch (AiGateway.AiUnavailableException e) {
            throw new BusinessException(503, "AI_UNAVAILABLE", e.getMessage());
        }
    }

    @GetMapping("/config")
    public ApiResponse<AiConfigGroupService.AiGroupView> config() {
        AiConfigGroupService.Snapshot snapshot = configService.snapshot();
        // 快照不含组 id，这里仅返回运行时生效配置摘要
        return ApiResponse.ok(new AiConfigGroupService.AiGroupView("", "运行中配置",
                snapshot.baseUrl(), snapshot.chatModel(), snapshot.answerModel(), snapshot.judgeModel(),
                snapshot.asrModel(), snapshot.embeddingModel(), 0, true,
                snapshot.apiKey().isBlank() ? "" : "***configured", ""));
    }

    public record JudgeCommand(String transcript) {
    }

    public record JudgeResponse(boolean question, String questionText) {
    }

    public record AnswerCommand(String question, String ragContext, Integer maxChars) {
    }

    public record AnswerResponse(String answer, List<JsonNode> ragRefs) {
    }

    public record AsrResponse(String text, int durationMs) {
    }

    public record EmbedCommand(List<String> texts) {
    }

    public record EmbedResponse(List<List<Double>> vectors) {
    }

    public record ChatCommand(String system, String user, boolean jsonMode, Integer maxTokens,
                              Double temperature, String model) {
    }

    public record ChatResponse(String content) {
    }
}
