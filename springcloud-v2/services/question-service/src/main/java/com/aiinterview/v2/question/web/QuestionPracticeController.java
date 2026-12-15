package com.aiinterview.v2.question.web;

import com.aiinterview.v2.common.api.ApiPaths;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.security.UserContext;
import com.aiinterview.v2.question.dto.QuestionView;
import com.aiinterview.v2.question.service.RecommendService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 刷题用户端接口（requireUserId，Task 7/8/9 继续追加 practice-sessions / ai-generate / review 端点）。
 * /recommend 为字面量路径，Spring 匹配优先于管理端 QuestionBankController 的 /{id} 模板，两者可共存。
 */
@RestController
@RequestMapping(ApiPaths.QUESTIONS)
public class QuestionPracticeController {

    private final RecommendService recommendService;

    public QuestionPracticeController(RecommendService recommendService) {
        this.recommendService = recommendService;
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
}
