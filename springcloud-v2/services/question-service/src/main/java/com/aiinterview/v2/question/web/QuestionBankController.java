package com.aiinterview.v2.question.web;

import com.aiinterview.v2.common.api.ApiPaths;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.common.security.UserContext;
import com.aiinterview.v2.question.dto.QuestionCommand;
import com.aiinterview.v2.question.dto.QuestionPageView;
import com.aiinterview.v2.question.dto.QuestionStatsView;
import com.aiinterview.v2.question.dto.QuestionView;
import com.aiinterview.v2.question.entity.QuestionStatus;
import com.aiinterview.v2.question.entity.QuestionType;
import com.aiinterview.v2.question.service.QuestionAdminService;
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

import java.util.Map;

/**
 * 题库管理对外接口（全部 requireAdmin，走网关 JWT 身份）。与用户端 controller 共用
 * ApiPaths.QUESTIONS 基址：/recommend、/ai-generate、/stats 等字面量路径优先于 /{id} 模板匹配。
 */
@RestController
@RequestMapping(ApiPaths.QUESTIONS)
public class QuestionBankController {

    private final QuestionAdminService questionAdminService;

    public QuestionBankController(QuestionAdminService questionAdminService) {
        this.questionAdminService = questionAdminService;
    }

    @GetMapping
    public ApiResponse<QuestionPageView> list(@RequestParam(required = false) String status,
                                              @RequestParam(required = false) String type,
                                              @RequestParam(required = false) String category,
                                              @RequestParam(required = false) String keyword,
                                              @RequestParam(defaultValue = "0") int page,
                                              @RequestParam(defaultValue = "20") int size) {
        UserContext.requirePermission(com.aiinterview.v2.common.security.AdminPermission.QUESTIONS_READ);
        return ApiResponse.ok(questionAdminService.list(parseStatus(status), parseType(type),
                category, keyword, page, size));
    }

    @GetMapping("/stats")
    public ApiResponse<QuestionStatsView> stats() {
        UserContext.requirePermission(com.aiinterview.v2.common.security.AdminPermission.QUESTIONS_READ);
        return ApiResponse.ok(questionAdminService.stats());
    }

    @PostMapping
    public ApiResponse<QuestionView> create(@Valid @RequestBody QuestionCommand command) {
        UserContext.requirePermission(com.aiinterview.v2.common.security.AdminPermission.QUESTIONS_WRITE);
        return ApiResponse.ok(questionAdminService.create(UserContext.requireUserId(), command));
    }

    @GetMapping("/{id}")
    public ApiResponse<QuestionView> get(@PathVariable String id) {
        UserContext.requirePermission(com.aiinterview.v2.common.security.AdminPermission.QUESTIONS_READ);
        return ApiResponse.ok(questionAdminService.get(id));
    }

    @PatchMapping("/{id}")
    public ApiResponse<QuestionView> update(@PathVariable String id,
                                            @Valid @RequestBody QuestionCommand command) {
        UserContext.requirePermission(com.aiinterview.v2.common.security.AdminPermission.QUESTIONS_WRITE);
        return ApiResponse.ok(questionAdminService.update(id, command));
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Map<String, Object>> delete(@PathVariable String id) {
        UserContext.requirePermission(com.aiinterview.v2.common.security.AdminPermission.QUESTIONS_WRITE);
        questionAdminService.delete(id);
        return ApiResponse.ok(Map.of("ok", true));
    }

    @PostMapping("/{id}/publish")
    public ApiResponse<QuestionView> publish(@PathVariable String id) {
        UserContext.requirePermission(com.aiinterview.v2.common.security.AdminPermission.QUESTIONS_WRITE);
        return ApiResponse.ok(questionAdminService.publish(id));
    }

    @PostMapping("/{id}/disable")
    public ApiResponse<QuestionView> disable(@PathVariable String id) {
        UserContext.requirePermission(com.aiinterview.v2.common.security.AdminPermission.QUESTIONS_WRITE);
        return ApiResponse.ok(questionAdminService.disable(id));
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
