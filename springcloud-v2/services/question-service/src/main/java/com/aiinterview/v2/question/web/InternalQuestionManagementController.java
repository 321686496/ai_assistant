package com.aiinterview.v2.question.web;

import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.question.dto.QuestionCommand;
import com.aiinterview.v2.question.service.AdminQuestionGeneration;
import com.aiinterview.v2.question.service.QuestionAdminService;
import com.aiinterview.v2.question.service.QuestionCategories;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/internal/questions")
public class InternalQuestionManagementController {
    private final QuestionCategories categories;
    private final AdminQuestionGeneration generation;
    private final QuestionAdminService questions;

    public InternalQuestionManagementController(QuestionCategories categories, AdminQuestionGeneration generation,
                                                QuestionAdminService questions) {
        this.categories = categories;
        this.generation = generation;
        this.questions = questions;
    }

    @GetMapping("/categories")
    public ApiResponse<List<QuestionCategories.Node>> categories() {
        return ApiResponse.ok(categories.list());
    }

    @PostMapping("/categories")
    public ApiResponse<QuestionCategories.Node> createCategory(@RequestBody @Valid QuestionCategories.Create command) {
        return ApiResponse.ok(categories.create(command));
    }

    @PostMapping("/categories/{id}/rename")
    public ApiResponse<QuestionCategories.Node> renameCategory(@PathVariable String id,
                                                                 @RequestBody @Valid QuestionCategories.Rename command) {
        return ApiResponse.ok(categories.rename(id, command));
    }

    @DeleteMapping("/categories/{id}")
    public ApiResponse<Map<String, Boolean>> deleteCategory(@PathVariable String id) {
        categories.delete(id);
        return ApiResponse.ok(Map.of("ok", true));
    }

    @PostMapping("/ai-preview")
    public ApiResponse<List<QuestionCommand>> preview(@RequestParam String operatorId,
                                                       @RequestBody @Valid AdminQuestionGeneration.Generate command) {
        return ApiResponse.ok(generation.generate(operatorId, command));
    }

    @PostMapping("/ai-import")
    public ApiResponse<QuestionAdminService.BatchResult> importDrafts(@RequestParam String operatorId,
                                                                      @RequestBody @Valid AdminQuestionGeneration.Import command) {
        return ApiResponse.ok(questions.importDrafts(operatorId, command.categoryId(), command.items()));
    }
}
