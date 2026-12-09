package com.aiinterview.v2.admin.client;

import com.aiinterview.v2.admin.dto.AiConfigCommand;
import com.aiinterview.v2.admin.dto.AiConfigView;
import com.aiinterview.v2.common.api.ApiResponse;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;

/**
 * ai-service 内部 AI 配置接口，返回值不含明文 apiKey。
 */
@FeignClient(name = "ai-service", path = "/internal/ai")
public interface AiAdminClient {

    @GetMapping("/config")
    ApiResponse<AiConfigView> getConfig();

    @PutMapping("/config")
    ApiResponse<AiConfigView> updateConfig(@RequestBody AiConfigCommand command);
}
