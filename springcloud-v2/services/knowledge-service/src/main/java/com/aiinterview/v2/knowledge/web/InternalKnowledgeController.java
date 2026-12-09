package com.aiinterview.v2.knowledge.web;

import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.knowledge.dto.SearchView;
import com.aiinterview.v2.knowledge.service.KnowledgeService;
import com.fasterxml.jackson.annotation.JsonAlias;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 服务间知识库契约：report-service 生成报告时拉取相关片段，admin 读取统计。
 */
@RestController
@RequestMapping("/internal/knowledge")
public class InternalKnowledgeController {

    private final KnowledgeService knowledgeService;

    public InternalKnowledgeController(KnowledgeService knowledgeService) {
        this.knowledgeService = knowledgeService;
    }

    @PostMapping("/search")
    public ApiResponse<SearchView> search(@RequestBody SearchCommand command) {
        return ApiResponse.ok(knowledgeService.search(command.userId(), command.query(), command.topK()));
    }

    @GetMapping("/stats")
    public ApiResponse<Map<String, Object>> stats() {
        return ApiResponse.ok(knowledgeService.stats());
    }

    public record SearchCommand(String userId, String query, @JsonAlias("top_k") Integer topK) {
    }
}
