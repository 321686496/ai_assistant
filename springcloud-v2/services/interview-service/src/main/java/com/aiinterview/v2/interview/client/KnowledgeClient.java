package com.aiinterview.v2.interview.client;

import com.aiinterview.v2.common.api.ApiResponse;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

import java.util.List;

/**
 * 知识库服务内部契约：双知识库（用户文档 + LLM Wiki）检索，供实时参考回答使用。
 */
@FeignClient(name = "knowledge-service", path = "/internal/knowledge")
public interface KnowledgeClient {

    @PostMapping("/search")
    ApiResponse<SearchView> search(@RequestBody SearchCommand command);

    record SearchCommand(String userId, String query, Integer topK) {
    }

    record Hit(String documentId, String documentName, String heading, String content,
               double score, String source) {
    }

    record SearchView(String query, String mode, List<Hit> hits) {
    }
}
