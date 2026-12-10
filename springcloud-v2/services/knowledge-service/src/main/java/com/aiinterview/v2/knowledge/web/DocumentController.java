package com.aiinterview.v2.knowledge.web;

import com.aiinterview.v2.common.api.ApiPaths;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.security.UserContext;
import com.aiinterview.v2.knowledge.dto.DocumentView;
import com.aiinterview.v2.knowledge.dto.SearchRequest;
import com.aiinterview.v2.knowledge.dto.SearchView;
import com.aiinterview.v2.knowledge.service.DualSearchService;
import com.aiinterview.v2.knowledge.service.KnowledgeService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Map;

/**
 * 面向 Web/App 的知识库入口：文档上传、列表、删除、重建索引与双库检索。
 */
@RestController
@RequestMapping(ApiPaths.KNOWLEDGE)
public class DocumentController {

    private final KnowledgeService knowledgeService;
    private final DualSearchService dualSearchService;

    public DocumentController(KnowledgeService knowledgeService, DualSearchService dualSearchService) {
        this.knowledgeService = knowledgeService;
        this.dualSearchService = dualSearchService;
    }

    @GetMapping("/documents")
    public ApiResponse<List<DocumentView>> list() {
        return ApiResponse.ok(knowledgeService.list(UserContext.requireUserId()));
    }

    @PostMapping("/documents")
    public ApiResponse<DocumentView> upload(@RequestParam("file") MultipartFile file) {
        return ApiResponse.ok(knowledgeService.upload(UserContext.requireUserId(), file));
    }

    @DeleteMapping("/documents/{id}")
    public ApiResponse<Void> delete(@PathVariable String id) {
        knowledgeService.delete(UserContext.requireUserId(), id);
        return ApiResponse.ok(null);
    }

    @PostMapping("/reindex")
    public ApiResponse<Map<String, Object>> reindex() {
        int count = knowledgeService.reindex(UserContext.requireUserId());
        return ApiResponse.ok(Map.of("reindexed", count));
    }

    @GetMapping("/mode")
    public ApiResponse<Map<String, Object>> mode() {
        return ApiResponse.ok(knowledgeService.mode());
    }

    @PostMapping("/search")
    public ApiResponse<SearchView> search(@Valid @RequestBody SearchRequest request) {
        return ApiResponse.ok(dualSearchService.search(UserContext.requireUserId(), request.query(),
                request.topK()));
    }
}
