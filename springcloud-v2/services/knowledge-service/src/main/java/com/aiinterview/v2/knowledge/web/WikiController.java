package com.aiinterview.v2.knowledge.web;

import com.aiinterview.v2.common.api.ApiPaths;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.common.security.UserContext;
import com.aiinterview.v2.knowledge.dto.SearchView;
import com.aiinterview.v2.knowledge.dto.WikiEntryView;
import com.aiinterview.v2.knowledge.service.WikiService;
import jakarta.validation.constraints.NotBlank;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/**
 * LLM Wiki 知识库：写操作需要管理员，读与检索对登录用户开放。
 */
@RestController
@RequestMapping(ApiPaths.KNOWLEDGE + "/wiki")
public class WikiController {

    private final WikiService wikiService;

    public WikiController(WikiService wikiService) {
        this.wikiService = wikiService;
    }

    @GetMapping
    public ApiResponse<List<WikiEntryView>> list(@RequestParam(required = false) String category) {
        return ApiResponse.ok(wikiService.list(category));
    }

    @GetMapping("/{id}")
    public ApiResponse<WikiEntryView> get(@PathVariable String id) {
        return ApiResponse.ok(wikiService.get(id));
    }

    /**
     * index 索引文件（markdown 清单），LLM 检索的输入，也可导出人工核对。
     */
    @GetMapping("/index")
    public ApiResponse<String> index() {
        return ApiResponse.ok(wikiService.indexFile());
    }

    /**
     * 上传文件 → AI 深度理解整理成 md 条目（标准入库流程）。
     */
    @PostMapping("/ingest")
    public ApiResponse<WikiEntryView> ingest(@RequestParam("file") MultipartFile file) {
        UserContext.requirePermission(com.aiinterview.v2.common.security.AdminPermission.KNOWLEDGE_WRITE);
        try {
            return ApiResponse.ok(wikiService.ingest(file.getOriginalFilename(), file.getBytes()));
        } catch (IOException e) {
            throw BusinessException.badRequest("READ_FAILED", "文件读取失败");
        }
    }

    @PostMapping("/search")
    public ApiResponse<SearchView> search(@RequestBody SearchCommand command) {
        return ApiResponse.ok(wikiService.search(command.query(), command.topK()));
    }

    @PostMapping
    public ApiResponse<WikiEntryView> create(@RequestBody WikiCommand command) {
        UserContext.requirePermission(com.aiinterview.v2.common.security.AdminPermission.KNOWLEDGE_WRITE);
        return ApiResponse.ok(wikiService.create(command.title(), command.category(),
                command.tags(), command.content()));
    }

    @PutMapping("/{id}")
    public ApiResponse<WikiEntryView> update(@PathVariable String id, @RequestBody WikiCommand command) {
        UserContext.requirePermission(com.aiinterview.v2.common.security.AdminPermission.KNOWLEDGE_WRITE);
        return ApiResponse.ok(wikiService.update(id, command.title(), command.category(),
                command.tags(), command.content()));
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(@PathVariable String id) {
        UserContext.requirePermission(com.aiinterview.v2.common.security.AdminPermission.KNOWLEDGE_WRITE);
        wikiService.delete(id);
        return ApiResponse.ok(null);
    }

    @PostMapping("/reindex")
    public ApiResponse<Map<String, Object>> reindex() {
        UserContext.requirePermission(com.aiinterview.v2.common.security.AdminPermission.KNOWLEDGE_WRITE);
        int count = wikiService.reindexAll();
        return ApiResponse.ok(Map.of("reindexed", count));
    }

    public record WikiCommand(String title, String category, String tags, String content) {
    }

    public record SearchCommand(@NotBlank String query, Integer topK) {
    }
}
