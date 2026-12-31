package com.aiinterview.v2.knowledge.web;

import com.aiinterview.v2.common.api.ApiPaths;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.security.UserContext;
import com.aiinterview.v2.knowledge.dto.DocumentView;
import com.aiinterview.v2.knowledge.entity.KnowledgeDocument;
import com.aiinterview.v2.knowledge.service.KnowledgeService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Map;

/**
 * 全局知识库管理入口（仅管理员）：上传行业专业知识/面试官资料，
 * 所有用户的面试检索与学习场景可见。
 */
@RestController
@RequestMapping(ApiPaths.KNOWLEDGE + "/admin")
public class GlobalDocController {

    private final KnowledgeService knowledgeService;

    public GlobalDocController(KnowledgeService knowledgeService) {
        this.knowledgeService = knowledgeService;
    }

    @GetMapping("/documents")
    public ApiResponse<List<DocumentView>> list() {
        UserContext.requirePermission(com.aiinterview.v2.common.security.AdminPermission.KNOWLEDGE_READ);
        return ApiResponse.ok(knowledgeService.listGlobal());
    }

    @PostMapping("/documents")
    public ApiResponse<DocumentView> upload(@RequestParam("file") MultipartFile file) {
        UserContext.requirePermission(com.aiinterview.v2.common.security.AdminPermission.KNOWLEDGE_WRITE);
        return ApiResponse.ok(knowledgeService.uploadGlobal(file));
    }

    @DeleteMapping("/documents/{id}")
    public ApiResponse<Void> delete(@PathVariable String id) {
        UserContext.requirePermission(com.aiinterview.v2.common.security.AdminPermission.KNOWLEDGE_WRITE);
        knowledgeService.deleteGlobal(id);
        return ApiResponse.ok(null);
    }

    @PostMapping("/documents/{id}/reindex")
    public ApiResponse<Map<String, Object>> reindex(@PathVariable String id) {
        UserContext.requirePermission(com.aiinterview.v2.common.security.AdminPermission.KNOWLEDGE_WRITE);
        KnowledgeDocument doc = knowledgeService.findGlobal(id);
        knowledgeService.reindexOne(doc.getId());
        return ApiResponse.ok(Map.of("reindexed", 1));
    }
}
