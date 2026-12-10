package com.aiinterview.v2.ai.web;

import com.aiinterview.v2.ai.service.AiConfigGroupService;
import com.aiinterview.v2.common.api.ApiPaths;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.security.UserContext;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * AI 配置组管理入口（仅管理员）：多组配置的增删改查、启用切换与试连通。
 */
@RestController
@RequestMapping(ApiPaths.API_V2 + "/ai")
public class AiAdminController {

    private final AiConfigGroupService configGroups;

    public AiAdminController(AiConfigGroupService configGroups) {
        this.configGroups = configGroups;
    }

    @GetMapping("/config-groups")
    public ApiResponse<List<AiConfigGroupService.AiGroupView>> list() {
        UserContext.requireAdmin();
        return ApiResponse.ok(configGroups.list());
    }

    @PostMapping("/config-groups")
    public ApiResponse<AiConfigGroupService.AiGroupView> create(
            @RequestBody AiConfigGroupService.AiGroupCommand command) {
        UserContext.requireAdmin();
        return ApiResponse.ok(configGroups.create(command));
    }

    @PutMapping("/config-groups/{id}")
    public ApiResponse<AiConfigGroupService.AiGroupView> update(
            @PathVariable String id, @RequestBody AiConfigGroupService.AiGroupCommand command) {
        UserContext.requireAdmin();
        return ApiResponse.ok(configGroups.update(id, command));
    }

    @DeleteMapping("/config-groups/{id}")
    public ApiResponse<Void> delete(@PathVariable String id) {
        UserContext.requireAdmin();
        configGroups.delete(id);
        return ApiResponse.ok(null);
    }

    @PostMapping("/config-groups/{id}/enable")
    public ApiResponse<AiConfigGroupService.AiGroupView> enable(@PathVariable String id) {
        UserContext.requireAdmin();
        return ApiResponse.ok(configGroups.enable(id));
    }

    @PostMapping("/config-groups/{id}/test")
    public ApiResponse<AiConfigGroupService.TestResult> test(@PathVariable String id) {
        UserContext.requireAdmin();
        return ApiResponse.ok(configGroups.test(id));
    }
}
