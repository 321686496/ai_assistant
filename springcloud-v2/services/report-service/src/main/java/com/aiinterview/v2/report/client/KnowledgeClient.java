package com.aiinterview.v2.report.client;

import com.aiinterview.v2.common.api.ApiResponse;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

import java.util.List;

/**
 * 知识库检索，用于在评分时注入用户认可的回答策略。
 */
@FeignClient(name = "knowledge-service", path = "/internal/knowledge")
public interface KnowledgeClient {

    @PostMapping("/search")
    ApiResponse<SearchResponse> search(@RequestBody SearchCommand command);

    record SearchCommand(String userId, String query, Integer topK) {
    }

    record SearchResponse(String query, List<Hit> hits) {
    }

    record Hit(String documentId, String documentName, String heading, String content, Double score) {
    }
}
