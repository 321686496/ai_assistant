package com.aiinterview.v2.knowledge.client;

import com.aiinterview.v2.common.api.ApiResponse;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

import java.util.List;

/**
 * AI 服务内部契约：知识库只需要向量化。
 */
@FeignClient(name = "ai-service", path = "/internal/ai")
public interface AiClient {

    @PostMapping("/embed")
    ApiResponse<EmbedResponse> embed(@RequestBody EmbedCommand command);

    record EmbedCommand(List<String> texts) {
    }

    record EmbedResponse(List<List<Double>> vectors) {
    }
}
