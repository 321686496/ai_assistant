package com.aiinterview.v2.question.web;

import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.question.dto.AiGenerateCommand;
import com.aiinterview.v2.question.dto.AiGenerateView;
import com.aiinterview.v2.question.dto.InternalAiGenerateCommand;
import com.aiinterview.v2.question.dto.QuestionCommand;
import com.aiinterview.v2.question.dto.QuestionPageView;
import com.aiinterview.v2.question.dto.QuestionStatsView;
import com.aiinterview.v2.question.dto.QuestionView;
import com.aiinterview.v2.question.entity.QuestionStatus;
import com.aiinterview.v2.question.entity.QuestionType;
import com.aiinterview.v2.question.service.AiGenerateService;
import com.aiinterview.v2.question.service.QuestionAdminService;
import com.aiinterview.v2.question.service.RecommendService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * admin-service 题库管理透传契约（Task 12 QuestionAdminClient 消费）。
 * 由 common-web InternalAuthFilter（X-Internal-Token）保护，不经网关，无 UserContext。
 * 路径与请求/响应形状与对外管理端一致（Produces 第 5 节）。
 * 另承载全局智能体的 recommend_questions / generate_question_set 工具后端（计划④ Task 3）。
 */
@RestController
@RequestMapping("/internal/questions")
public class InternalQuestionController {

    private final QuestionAdminService questionAdminService;
    private final RecommendService recommendService;
    private final AiGenerateService aiGenerateService;

    public InternalQuestionController(QuestionAdminService questionAdminService,
                                      RecommendService recommendService,
                                      AiGenerateService aiGenerateService) {
        this.questionAdminService = questionAdminService;
        this.recommendService = recommendService;
        this.aiGenerateService = aiGenerateService;
    }

    @GetMapping
    public ApiResponse<QuestionPageView> list(@RequestParam(required = false) String status,
                                              @RequestParam(required = false) String type,
                                              @RequestParam(required = false) String category,
                                              @RequestParam(required = false) String keyword,
                                              @RequestParam(defaultValue = "0") int page,
                                              @RequestParam(defaultValue = "20") int size,
                                              @RequestParam(required = false) String categoryId,
                                              @RequestParam(required = false) com.aiinterview.v2.question.entity.Difficulty difficulty,
                                              @RequestParam(required = false) com.aiinterview.v2.question.entity.QuestionSource source) {
        if (categoryId == null && difficulty == null && source == null) {
            return ApiResponse.ok(questionAdminService.list(parseStatus(status), parseType(type), category, keyword, page, size));
        }
        return ApiResponse.ok(questionAdminService.list(parseStatus(status), parseType(type),
                category, keyword, page, size, categoryId, difficulty, source));
    }

    @PostMapping
    public ApiResponse<QuestionView> create(@Valid @RequestBody QuestionCommand command) {
        return ApiResponse.ok(questionAdminService.create("admin-internal", command));
    }

    @GetMapping("/{id}")
    public ApiResponse<QuestionView> get(@PathVariable String id) {
        return ApiResponse.ok(questionAdminService.get(id));
    }

    @PostMapping("/{id}/update")
    public ApiResponse<QuestionView> updateViaPost(@PathVariable String id,
                                                   @Valid @RequestBody QuestionCommand command) {
        return update(id, command);
    }

    @PatchMapping("/{id}")
    public ApiResponse<QuestionView> update(@PathVariable String id,
                                            @Valid @RequestBody QuestionCommand command) {
        return ApiResponse.ok(questionAdminService.update(id, command));
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Map<String, Object>> delete(@PathVariable String id) {
        questionAdminService.delete(id);
        return ApiResponse.ok(Map.of("ok", true));
    }

    @PostMapping("/{id}/publish")
    public ApiResponse<QuestionView> publish(@PathVariable String id) {
        return ApiResponse.ok(questionAdminService.publish(id));
    }

    @PostMapping("/{id}/disable")
    public ApiResponse<QuestionView> disable(@PathVariable String id) {
        return ApiResponse.ok(questionAdminService.disable(id));
    }

    @GetMapping("/stats")
    public ApiResponse<QuestionStatsView> stats() {
        return ApiResponse.ok(questionAdminService.stats());
    }

    /** 智能体工具 recommend_questions 后端：userId 显式归属，形状与对外用户端推荐一致。 */
    @GetMapping("/recommend")
    public ApiResponse<List<QuestionView>> recommend(@RequestParam String userId,
                                                     @RequestParam(required = false) String positionId,
                                                     @RequestParam(required = false) String resumeId,
                                                     @RequestParam(required = false) Integer size) {
        List<QuestionView> views = recommendService.recommend(userId, positionId, resumeId, size)
                .stream()
                .map(question -> QuestionView.from(question, false))
                .toList();
        return ApiResponse.ok(views);
    }

    /** 智能体工具 generate_question_set 后端：配额扣减/退款在 AiGenerateService 内完成。 */
    @PostMapping("/ai-generate")
    public ApiResponse<AiGenerateView> aiGenerate(@RequestBody InternalAiGenerateCommand command) {
        if (command == null || command.userId() == null || command.userId().isBlank()) {
            throw BusinessException.badRequest("EMPTY_USER_ID", "userId 不能为空");
        }
        AiGenerateView view = aiGenerateService.generate(command.userId(),
                new AiGenerateCommand(command.positionId(), command.resumeId(), command.count(),
                        command.types(), command.requestId(), command.topic()));
        return ApiResponse.ok(view);
    }

    private QuestionStatus parseStatus(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return QuestionStatus.valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw BusinessException.badRequest("INVALID_STATUS", "非法的题目状态：" + value);
        }
    }

    private QuestionType parseType(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return QuestionType.valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw BusinessException.badRequest("INVALID_TYPE", "非法的题目类型：" + value);
        }
    }
}
