package com.aiinterview.v2.question.service;

import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.common.feign.client.AiQuestionsClient;
import com.aiinterview.v2.question.dto.PracticeRecordView;
import com.aiinterview.v2.question.dto.QuestionCommand;
import com.aiinterview.v2.question.entity.Difficulty;
import com.aiinterview.v2.question.entity.QuestionType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

@Service
public class AdminQuestionGeneration {
    public record Generate(@NotBlank @Size(max = 36) String categoryId,
                           @NotBlank @Size(max = 120) String topic,
                           QuestionType type, Difficulty difficulty, @Min(1) @Max(10) int count) {}
    public record Import(@NotBlank @Size(max = 36) String categoryId,
                         @NotNull @Size(min = 1, max = 10) List<@NotNull @Valid QuestionCommand> items) {}

    private final QuestionCategories categories;
    private final AiQuestionsClient ai;
    private final QuestionAiGateway gateway;

    public AdminQuestionGeneration(QuestionCategories categories, AiQuestionsClient ai, QuestionAiGateway gateway) {
        this.categories = categories;
        this.ai = ai;
        this.gateway = gateway;
    }

    public List<QuestionCommand> generate(String operatorId, Generate command) {
        String path = categories.path(command.categoryId());
        String requestId = QuestionAiGateway.normalizeRequestId(null);
        var result = gateway.call(operatorId, null, "admin-generate", requestId, "后台批量出题", () -> {
            var context = com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode();
            context.put("categoryPath", path);
            if (command.difficulty() != null) context.put("targetDifficulty", command.difficulty().name());
            var response = ai.generateQuestionSet(new AiQuestionsClient.QuestionGenCommand(
                    operatorId, requestId, context, null, command.count(),
                    command.type() == null ? null : List.of(command.type().name()), command.topic().strip()));
            if (response == null || !response.success() || response.data() == null) {
                throw BusinessException.badRequest("AI_GENERATION_FAILED", "AI 出题失败，请稍后重试");
            }
            return response.data();
        });
        if (!result.generated()) throw new BusinessException(502, "AI_GENERATION_FAILED", result.error());
        var drafts = new ArrayList<QuestionCommand>();
        for (var item : result.payload().path("questions")) {
            String title = item.path("title").asText("").strip();
            if (title.isEmpty() || title.length() > 200) continue;
            var type = command.type() == null
                    ? QuestionType.parseOrDefault(item.path("type").asText(), QuestionType.CONCEPT) : command.type();
            String difficulty = command.difficulty() == null
                    ? item.path("difficulty").asText("MEDIUM") : command.difficulty().name();
            drafts.add(new QuestionCommand(title, item.path("content").asText(""), type.name(), null,
                    difficulty, PracticeRecordView.stringList(item.path("tags")),
                    item.path("referenceAnswer").asText(""), "DRAFT", command.categoryId()));
            if (drafts.size() == command.count()) break;
        }
        if (drafts.isEmpty()) throw new BusinessException(502, "AI_EMPTY_RESULT", "AI 未返回有效题目，请调整主题后重试");
        return drafts;
    }
}
