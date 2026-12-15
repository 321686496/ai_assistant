package com.aiinterview.v2.question.web;

import com.aiinterview.v2.common.api.ApiPaths;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.security.UserContext;
import com.aiinterview.v2.question.dto.AiGenerateCommand;
import com.aiinterview.v2.question.dto.AiGenerateView;
import com.aiinterview.v2.question.dto.QuestionView;
import com.aiinterview.v2.question.service.AiGenerateService;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * AI 生题与采纳端点（requireUserId）。生题扣 aiQuestionGen 配额、失败返回 generated=false 不抛 5xx；
 * 采纳把 AI 题入库为 AI_ADOPTED 并回写作答记录，重复调用幂等。
 */
@RestController
@RequestMapping(ApiPaths.QUESTIONS)
public class QuestionAiGenerateController {

    private final AiGenerateService aiGenerateService;

    public QuestionAiGenerateController(AiGenerateService aiGenerateService) {
        this.aiGenerateService = aiGenerateService;
    }

    @PostMapping("/ai-generate")
    public ApiResponse<AiGenerateView> aiGenerate(@RequestBody AiGenerateCommand command) {
        return ApiResponse.ok(aiGenerateService.generate(UserContext.requireUserId(), command));
    }

    /** 采纳入库：返回完整题目视图（含参考答案），供刷题页展示入库结果。 */
    @PostMapping("/practice-records/{recordId}/adopt")
    public ApiResponse<QuestionView> adopt(@PathVariable String recordId) {
        return ApiResponse.ok(QuestionView.from(aiGenerateService.adopt(UserContext.requireUserId(), recordId), true));
    }
}
