package com.aiinterview.v2.ai.assistant;

import com.aiinterview.v2.ai.assistant.AssistantActionService.ConfirmResult;
import com.aiinterview.v2.ai.assistant.AssistantSessionService.MessageView;
import com.aiinterview.v2.ai.assistant.AssistantSessionService.SendMessageView;
import com.aiinterview.v2.ai.assistant.AssistantSessionService.SessionView;
import com.aiinterview.v2.common.api.ApiError;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.security.UserContext;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 全局智能体对外网关接口（/api/v2/ai/** 路由已存在，UserContext 鉴权）。
 * 合同见计划四 Produces 第 1/4 节；requestId 幂等与确认动作状态机在 Service 层。
 */
@RestController
@RequestMapping("/api/v2/ai/assistant/sessions")
public class AssistantController {

    private final AssistantSessionService sessions;
    private final AssistantActionService actions;

    public AssistantController(AssistantSessionService sessions, AssistantActionService actions) {
        this.sessions = sessions;
        this.actions = actions;
    }

    public record CreateRequest(String title) {
    }

    public record SendRequest(@NotBlank @Size(max = 36) String requestId,
                              @NotBlank @Size(max = 12000) String content) {
    }

    public record ActionConfirmView(String actionId, String status, String toolName,
                                    JsonNode result, ApiError error) {

        static ActionConfirmView of(ConfirmResult result) {
            return new ActionConfirmView(result.actionId(), result.status(), result.toolName(),
                    result.result(), result.error());
        }
    }

    @PostMapping
    public ApiResponse<SessionView> create(@RequestBody(required = false) CreateRequest request) {
        return ApiResponse.ok(sessions.create(UserContext.requireUserId(),
                request == null ? null : request.title()));
    }

    @GetMapping
    public ApiResponse<List<SessionView>> list() {
        return ApiResponse.ok(sessions.list(UserContext.requireUserId()));
    }

    @GetMapping("/{sessionId}/messages")
    public ApiResponse<List<MessageView>> messages(@PathVariable String sessionId) {
        return ApiResponse.ok(sessions.messages(UserContext.requireUserId(), sessionId));
    }

    @PostMapping("/{sessionId}/messages")
    public ApiResponse<SendMessageView> send(@PathVariable String sessionId,
                                             @Valid @RequestBody SendRequest request) {
        return ApiResponse.ok(sessions.send(UserContext.requireUserId(), sessionId,
                request.requestId(), request.content()));
    }

    @PostMapping("/{sessionId}/actions/{actionId}/confirm")
    public ApiResponse<ActionConfirmView> confirm(@PathVariable String sessionId,
                                                  @PathVariable String actionId) {
        return ApiResponse.ok(ActionConfirmView.of(
                actions.confirm(UserContext.requireUserId(), sessionId, actionId)));
    }
}
