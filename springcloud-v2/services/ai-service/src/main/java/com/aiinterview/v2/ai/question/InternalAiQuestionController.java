package com.aiinterview.v2.ai.question;

import com.aiinterview.v2.common.api.ApiError;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.feign.client.AiQuestionsClient;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * question-service → ai-service 的内部契约实现（AiQuestionsClient 的服务端，计划③ Produces 第 6 节）。
 * 由 common-web InternalAuthFilter 保护；失败/降级返回 success=false 的 ApiResponse（HTTP 200 不抛 5xx）。
 */
@RestController
@RequestMapping("/internal/ai/questions")
public class InternalAiQuestionController {

    private final AiQuestionGenAgent questionGenAgent;
    private final AnswerFeedbackAgent feedbackAgent;

    public InternalAiQuestionController(AiQuestionGenAgent questionGenAgent, AnswerFeedbackAgent feedbackAgent) {
        this.questionGenAgent = questionGenAgent;
        this.feedbackAgent = feedbackAgent;
    }

    @PostMapping("/generate")
    public ApiResponse<JsonNode> generate(@RequestBody AiQuestionsClient.QuestionGenCommand command) {
        JsonNode result = questionGenAgent.generate(command.userId(), command.requestId(),
                command.positionAnalysis(), command.resumeProfile(), command.count(), command.types(),
                command.topic());
        return toResponse(result);
    }

    @PostMapping("/feedback")
    public ApiResponse<JsonNode> feedback(@RequestBody AiQuestionsClient.FeedbackCommand command) {
        JsonNode result = feedbackAgent.feedback(command.userId(), command.recordId(), command.question(),
                command.questionType(), command.userAnswer(), command.referenceAnswer());
        return toResponse(result);
    }

    /** 失败信封：`ApiResponse.failure` 工厂只返回 Void 泛型，这里显式构造同泛型实例保持契约签名。 */
    private ApiResponse<JsonNode> toResponse(JsonNode result) {
        if (result.path("generated").asBoolean(false)) {
            return ApiResponse.ok(result);
        }
        return new ApiResponse<>(false, null, new ApiError(
                result.path("code").asText("AI_GENERATION_FAILED"),
                result.path("error").asText("AI 生成失败")));
    }
}
