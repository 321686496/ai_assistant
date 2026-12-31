package com.aiinterview.v2.admin.client;

import com.aiinterview.v2.common.api.ApiResponse;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.Map;

/**
 * question-service 内部题库契约（计划③ Task 4 InternalQuestionController 的服务端）。
 * 返回 JsonNode 原样透传（QuestionPageView/QuestionView/QuestionStatsView 形状见计划③ Produces 第 4/5 节）。
 */
@FeignClient(name = "question-service", path = "/internal/questions")
public interface QuestionAdminClient {

    @GetMapping
    ApiResponse<JsonNode> list(@RequestParam("status") String status,
                               @RequestParam("type") String type,
                               @RequestParam("category") String category,
                               @RequestParam("keyword") String keyword,
                               @RequestParam("page") int page,
                               @RequestParam("size") int size,
                               @RequestParam("categoryId") String categoryId,
                               @RequestParam("difficulty") String difficulty,
                               @RequestParam("source") String source);

    @GetMapping("/categories")
    ApiResponse<JsonNode> categories();

    @PostMapping("/categories")
    ApiResponse<JsonNode> createCategory(@RequestBody JsonNode body);

    @PostMapping("/categories/{id}/rename")
    ApiResponse<JsonNode> renameCategory(@PathVariable("id") String id, @RequestBody JsonNode body);

    @DeleteMapping("/categories/{id}")
    ApiResponse<JsonNode> deleteCategory(@PathVariable("id") String id);

    @PostMapping("/ai-preview")
    ApiResponse<JsonNode> preview(@RequestParam("operatorId") String operatorId, @RequestBody JsonNode body);

    @PostMapping("/ai-import")
    ApiResponse<JsonNode> importDrafts(@RequestParam("operatorId") String operatorId, @RequestBody JsonNode body);

    @PostMapping
    ApiResponse<JsonNode> create(@RequestBody JsonNode body);

    @GetMapping("/{id}")
    ApiResponse<JsonNode> get(@PathVariable("id") String id);

    @PostMapping("/{id}/update")
    ApiResponse<JsonNode> update(@PathVariable("id") String id, @RequestBody JsonNode body);

    @DeleteMapping("/{id}")
    ApiResponse<Map<String, Object>> delete(@PathVariable("id") String id);

    @PostMapping("/{id}/publish")
    ApiResponse<JsonNode> publish(@PathVariable("id") String id);

    @PostMapping("/{id}/disable")
    ApiResponse<JsonNode> disable(@PathVariable("id") String id);

    @GetMapping("/stats")
    ApiResponse<JsonNode> stats();
}
