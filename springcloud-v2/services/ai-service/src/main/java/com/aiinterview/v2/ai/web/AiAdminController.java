package com.aiinterview.v2.ai.web;

import com.aiinterview.v2.ai.assistant.AgentToolRegistry;
import com.aiinterview.v2.ai.assistant.CustomToolExecutor;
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
 * AI 配置管理入口（仅管理员）：模型配置组 + 智能体工具后台配置。
 * 工具配置变更主动失效缓存，下一条对话立即生效。
 */
@RestController
@RequestMapping(ApiPaths.API_V2 + "/ai")
public class AiAdminController {

    private final AiConfigGroupService configGroups;
    private final AgentToolRegistry toolRegistry;
    private final CustomToolExecutor toolExecutor;

    public AiAdminController(AiConfigGroupService configGroups, AgentToolRegistry toolRegistry,
                             CustomToolExecutor toolExecutor) {
        this.configGroups = configGroups;
        this.toolRegistry = toolRegistry;
        this.toolExecutor = toolExecutor;
    }

    // ---------- 模型配置组 ----------

    @GetMapping("/config-groups")
    public ApiResponse<List<AiConfigGroupService.AiGroupView>> list() {
        UserContext.requirePermission(com.aiinterview.v2.common.security.AdminPermission.AI_READ);
        return ApiResponse.ok(configGroups.list());
    }

    @PostMapping("/config-groups")
    public ApiResponse<AiConfigGroupService.AiGroupView> create(
            @RequestBody AiConfigGroupService.AiGroupCommand command) {
        UserContext.requirePermission(com.aiinterview.v2.common.security.AdminPermission.AI_WRITE);
        return ApiResponse.ok(configGroups.create(command));
    }

    @PutMapping("/config-groups/{id}")
    public ApiResponse<AiConfigGroupService.AiGroupView> update(
            @PathVariable String id, @RequestBody AiConfigGroupService.AiGroupCommand command) {
        UserContext.requirePermission(com.aiinterview.v2.common.security.AdminPermission.AI_WRITE);
        return ApiResponse.ok(configGroups.update(id, command));
    }

    @DeleteMapping("/config-groups/{id}")
    public ApiResponse<Void> delete(@PathVariable String id) {
        UserContext.requirePermission(com.aiinterview.v2.common.security.AdminPermission.AI_WRITE);
        configGroups.delete(id);
        return ApiResponse.ok(null);
    }

    @PostMapping("/config-groups/{id}/enable")
    public ApiResponse<AiConfigGroupService.AiGroupView> enable(@PathVariable String id) {
        UserContext.requirePermission(com.aiinterview.v2.common.security.AdminPermission.AI_WRITE);
        return ApiResponse.ok(configGroups.enable(id));
    }

    @PostMapping("/config-groups/{id}/test")
    public ApiResponse<AiConfigGroupService.TestResult> test(@PathVariable String id) {
        UserContext.requirePermission(com.aiinterview.v2.common.security.AdminPermission.AI_WRITE);
        return ApiResponse.ok(configGroups.test(id));
    }

    // ---------- 智能体工具配置 ----------

    public record EnableCommand(boolean enabled) {
    }

    public record DescriptionCommand(String description) {
    }

    @GetMapping("/tools")
    public ApiResponse<List<AgentToolRegistry.ToolView>> listTools() {
        UserContext.requirePermission(com.aiinterview.v2.common.security.AdminPermission.TOOLS_READ);
        return ApiResponse.ok(toolRegistry.listTools());
    }

    @PutMapping("/tools/builtin/{name}/enabled")
    public ApiResponse<AgentToolRegistry.ToolView> setBuiltinEnabled(
            @PathVariable String name, @RequestBody EnableCommand command) {
        UserContext.requirePermission(com.aiinterview.v2.common.security.AdminPermission.TOOLS_WRITE);
        return ApiResponse.ok(toolRegistry.setBuiltinEnabled(name, command.enabled()));
    }

    @PutMapping("/tools/builtin/{name}/description")
    public ApiResponse<AgentToolRegistry.ToolView> updateBuiltinDescription(
            @PathVariable String name, @RequestBody DescriptionCommand command) {
        UserContext.requirePermission(com.aiinterview.v2.common.security.AdminPermission.TOOLS_WRITE);
        return ApiResponse.ok(toolRegistry.updateBuiltinDescription(name, command.description()));
    }

    @PostMapping("/tools/custom")
    public ApiResponse<AgentToolRegistry.ToolView> createCustom(
            @RequestBody AgentToolRegistry.CustomToolCommand command) {
        UserContext.requirePermission(com.aiinterview.v2.common.security.AdminPermission.TOOLS_WRITE);
        return ApiResponse.ok(toolRegistry.createCustom(command));
    }

    @PutMapping("/tools/custom/{id}")
    public ApiResponse<AgentToolRegistry.ToolView> updateCustom(
            @PathVariable String id, @RequestBody AgentToolRegistry.CustomToolCommand command) {
        UserContext.requirePermission(com.aiinterview.v2.common.security.AdminPermission.TOOLS_WRITE);
        return ApiResponse.ok(toolRegistry.updateCustom(id, command));
    }

    @DeleteMapping("/tools/custom/{id}")
    public ApiResponse<Void> deleteCustom(@PathVariable String id) {
        UserContext.requirePermission(com.aiinterview.v2.common.security.AdminPermission.TOOLS_WRITE);
        toolRegistry.deleteCustom(id);
        return ApiResponse.ok(null);
    }

    @PutMapping("/tools/custom/{id}/enabled")
    public ApiResponse<AgentToolRegistry.ToolView> setCustomEnabled(
            @PathVariable String id, @RequestBody EnableCommand command) {
        UserContext.requirePermission(com.aiinterview.v2.common.security.AdminPermission.TOOLS_WRITE);
        return ApiResponse.ok(toolRegistry.setCustomEnabled(id, command.enabled()));
    }

    @PostMapping("/tools/custom/{id}/test")
    public ApiResponse<CustomToolExecutor.TestOutcome> testCustom(@PathVariable String id) {
        UserContext.requirePermission(com.aiinterview.v2.common.security.AdminPermission.TOOLS_WRITE);
        return ApiResponse.ok(toolExecutor.test(toolRegistry.customById(id)));
    }
}
