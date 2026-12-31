package com.aiinterview.v2.question.web;

import com.aiinterview.v2.common.api.ApiPaths;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.security.UserContext;
import com.aiinterview.v2.question.dto.AnswerResultView;
import com.aiinterview.v2.question.dto.AnswerSubmitCommand;
import com.aiinterview.v2.question.dto.PracticeRecordView;
import com.aiinterview.v2.question.dto.PracticeSessionCreateCommand;
import com.aiinterview.v2.question.dto.PracticeSessionView;
import com.aiinterview.v2.question.dto.QuestionView;
import com.aiinterview.v2.question.dto.SelfRatingCommand;
import com.aiinterview.v2.question.service.PracticeSessionService;
import com.aiinterview.v2.question.service.RecommendService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 刷题用户端接口（requireUserId，Task 8/9 继续追加 ai-generate / adopt / review 端点）。
 * /recommend 为字面量路径，Spring 匹配优先于管理端 QuestionBankController 的 /{id} 模板，两者可共存。
 */
@RestController
@RequestMapping(ApiPaths.QUESTIONS)
public class QuestionPracticeController {

    private final RecommendService recommendService;
    private final PracticeSessionService practiceSessionService;

    public QuestionPracticeController(RecommendService recommendService,
                                      PracticeSessionService practiceSessionService) {
        this.recommendService = recommendService;
        this.practiceSessionService = practiceSessionService;
    }

    @GetMapping("/recommend")
    public ApiResponse<List<QuestionView>> recommend(@RequestParam(required = false) String positionId,
                                                     @RequestParam(required = false) String resumeId,
                                                     @RequestParam(required = false) Integer size) {
        String userId = UserContext.requireUserId();
        // 推荐场景不下发参考答案，避免刷题页面提前泄题
        List<QuestionView> views = recommendService.recommend(userId, positionId, resumeId, size)
                .stream()
                .map(question -> QuestionView.from(question, false))
                .toList();
        return ApiResponse.ok(views);
    }

    @PostMapping("/practice-sessions")
    public ApiResponse<PracticeSessionView> createSession(@Valid @RequestBody PracticeSessionCreateCommand command) {
        return ApiResponse.ok(practiceSessionService.create(UserContext.requireUserId(), command));
    }

    @GetMapping("/practice-sessions")
    public ApiResponse<List<PracticeSessionView>> listSessions(@RequestParam(required = false) String status,
                                                               @RequestParam(defaultValue = "0") int page,
                                                               @RequestParam(defaultValue = "10") int size) {
        return ApiResponse.ok(practiceSessionService.list(UserContext.requireUserId(), status, page, size));
    }

    @GetMapping("/practice-sessions/{sessionId}")
    public ApiResponse<PracticeSessionView> sessionDetail(@PathVariable String sessionId) {
        return ApiResponse.ok(practiceSessionService.detail(UserContext.requireUserId(), sessionId));
    }

    @PostMapping("/practice-sessions/{sessionId}/answers")
    public ApiResponse<AnswerResultView> answer(@PathVariable String sessionId,
                                                @Valid @RequestBody AnswerSubmitCommand command) {
        return ApiResponse.ok(practiceSessionService.answer(UserContext.requireUserId(), sessionId, command));
    }

    @PostMapping("/practice-sessions/{sessionId}/records/{recordId}/self-rating")
    public ApiResponse<PracticeRecordView> selfRating(@PathVariable String sessionId,
                                                      @PathVariable String recordId,
                                                      @Valid @RequestBody SelfRatingCommand command) {
        return ApiResponse.ok(practiceSessionService.applySelfRating(UserContext.requireUserId(),
                sessionId, recordId, command));
    }

    @PostMapping("/practice-sessions/{sessionId}/records/{recordId}/retry-grading")
    public ApiResponse<PracticeRecordView> retryGrading(@PathVariable String sessionId,
                                                        @PathVariable String recordId) {
        return ApiResponse.ok(practiceSessionService.retryGrading(UserContext.requireUserId(), sessionId, recordId));
    }

    @PostMapping("/practice-sessions/{sessionId}/finish")
    public ApiResponse<PracticeSessionView> finish(@PathVariable String sessionId) {
        return ApiResponse.ok(practiceSessionService.finish(UserContext.requireUserId(), sessionId));
    }
}
