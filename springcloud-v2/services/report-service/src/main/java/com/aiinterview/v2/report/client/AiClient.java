package com.aiinterview.v2.report.client;

import com.aiinterview.v2.common.api.ApiResponse;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

/**
 * AI 服务内部契约：报告只需要 chat（严格 JSON 模式）。
 */
@FeignClient(name = "ai-service", path = "/internal/ai")
public interface AiClient {

    @PostMapping("/chat")
    ApiResponse<ChatResponse> chat(@RequestBody ChatCommand command);

    record ChatCommand(String system, String user, boolean jsonMode, Integer maxTokens,
                       Double temperature, String model) {
    }

    record ChatResponse(String content) {
    }
}
