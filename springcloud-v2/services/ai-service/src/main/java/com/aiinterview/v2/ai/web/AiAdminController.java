package com.aiinterview.v2.ai.web;

import com.aiinterview.v2.ai.service.AiConfigService;
import com.aiinterview.v2.common.api.ApiPaths;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.security.UserContext;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理后台的 AI 配置入口，仅管理员可访问；API Key 只写不读。
 */
@RestController
@RequestMapping(ApiPaths.API_V2 + "/ai")
public class AiAdminController {

    private final AiConfigService configService;

    public AiAdminController(AiConfigService configService) {
        this.configService = configService;
    }

    @GetMapping("/config")
    public ApiResponse<AiConfigService.ConfigView> config() {
        UserContext.requireAdmin();
        return ApiResponse.ok(configService.view());
    }

    @PutMapping("/config")
    public ApiResponse<AiConfigService.ConfigView> update(@RequestBody AiConfigService.ConfigCommand command) {
        UserContext.requireAdmin();
        return ApiResponse.ok(configService.update(command));
    }
}
