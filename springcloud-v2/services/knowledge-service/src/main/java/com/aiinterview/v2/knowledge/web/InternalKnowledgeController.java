package com.aiinterview.v2.knowledge.web;

import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.knowledge.dto.SearchView;
import com.aiinterview.v2.knowledge.service.DualSearchService;
import com.aiinterview.v2.knowledge.service.KnowledgeService;
import com.fasterxml.jackson.annotation.JsonAlias;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 服务间知识库契约：实时回答/报告生成时检索双知识库（用户文档 + LLM Wiki），admin 读取统计。
 */
@RestController
@RequestMapping("/internal/knowledge")
public class InternalKnowledgeController {

    private final KnowledgeService knowledgeService;
    private final DualSearchService dualSearchService;

    public InternalKnowledgeController(KnowledgeService knowledgeService, DualSearchService dualSearchService) {
        this.knowledgeService = knowledgeService;
        this.dualSearchService = dualSearchService;
    }

    @PostMapping("/search")
    public ApiResponse<SearchView> search(@RequestBody SearchCommand command) {
        return ApiResponse.ok(dualSearchService.search(command.userId(), command.query(), command.topK()));
    }

    @GetMapping("/stats")
    public ApiResponse<Map<String, Object>> stats() {
        return ApiResponse.ok(knowledgeService.stats());
    }

    /**
     * 文本抽取内部接口：career-service 简历解析复用（文件字节以 base64 传输）。
     */
    @PostMapping("/extract")
    public ApiResponse<KnowledgeService.ExtractView> extract(@RequestBody ExtractCommand command) {
        return ApiResponse.ok(knowledgeService.extractInternal(command.filename(), command.contentBase64()));
    }

    public record ExtractCommand(String filename, String contentBase64) {
    }

    public record SearchCommand(String userId, String query, @JsonAlias("top_k") Integer topK) {
    }
}
