package com.aiinterview.v2.ai.assistant;

import com.aiinterview.v2.ai.assistant.AssistantActionService.ConfirmResult;
import com.aiinterview.v2.ai.assistant.AssistantSessionService.MessageView;
import com.aiinterview.v2.ai.assistant.AssistantSessionService.SendMessageView;
import com.aiinterview.v2.ai.assistant.AssistantSessionService.SessionView;
import com.aiinterview.v2.common.api.ApiError;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.common.security.UserContext;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 全局智能体对外网关接口（/api/v2/ai/** 路由已存在，UserContext 鉴权）。
 * 合同见计划四 Produces 第 1/4 节；requestId 幂等与确认动作状态机在 Service 层。
 * 另提供 SSE 流式发送端点 /messages/stream（思考/正文/工具/完成/错误事件），非流式 /messages 保持不变。
 */
@RestController
@RequestMapping("/api/v2/ai/assistant/sessions")
public class AssistantController {

    private static final Logger log = LoggerFactory.getLogger(AssistantController.class);
    /** 单次流式对话最长占用时间：覆盖最多 5 轮工具循环（生题工具单次可能耗时 1~2 分钟）。 */
    static final long STREAM_TIMEOUT_MS = 300_000L;

    private final AssistantSessionService sessions;
    private final AssistantActionService actions;
    private final TaskExecutor executor;
    private final ObjectMapper mapper;

    public AssistantController(AssistantSessionService sessions, AssistantActionService actions,
                               @Qualifier("applicationTaskExecutor") TaskExecutor executor,
                               ObjectMapper mapper) {
        this.sessions = sessions;
        this.actions = actions;
        this.executor = executor;
        this.mapper = mapper;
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

    /**
     * 流式发送（text/event-stream）。事件序列：thinking* / tool_start / tool_end / delta* / done，
     * 失败时以 error 收尾。会话归属在建立流之前同步校验，404 走统一异常处理（返回 JSON 而非事件流）。
     */
    @PostMapping(value = "/{sessionId}/messages/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter sendStream(@PathVariable String sessionId, @Valid @RequestBody SendRequest request) {
        String userId = UserContext.requireUserId();
        sessions.assertOwned(userId, sessionId);
        SseEmitter emitter = createEmitter();
        AssistantStreamWriter writer = new AssistantStreamWriter(emitter, mapper);
        emitter.onCompletion(writer::markClosed);
        emitter.onTimeout(writer::markClosed);
        emitter.onError(error -> writer.markClosed());
        executor.execute(() -> {
            try {
                SendMessageView view = sessions.sendStream(userId, sessionId,
                        request.requestId(), request.content(), writer);
                writer.event("done", view);
            } catch (BusinessException e) {
                writer.event("error", errorPayload(e.getCode(), e.getMessage()));
            } catch (Exception e) {
                log.error("智能体流式对话异常 sessionId={}", sessionId, e);
                writer.event("error", errorPayload("INTERNAL_ERROR", "生成失败，请稍后重试"));
            } finally {
                try {
                    emitter.complete();
                } catch (Exception ignored) {
                    // 客户端已断开时 complete 可能抛异常，忽略
                }
            }
        });
        return emitter;
    }

    /** 单独抽出便于测试替换为可控的 SseEmitter。 */
    protected SseEmitter createEmitter() {
        return new SseEmitter(STREAM_TIMEOUT_MS);
    }

    private static Map<String, Object> errorPayload(String code, String message) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("code", code);
        payload.put("message", message);
        return payload;
    }

    @PostMapping("/{sessionId}/actions/{actionId}/confirm")
    public ApiResponse<ActionConfirmView> confirm(@PathVariable String sessionId,
                                                  @PathVariable String actionId) {
        return ApiResponse.ok(ActionConfirmView.of(
                actions.confirm(UserContext.requireUserId(), sessionId, actionId)));
    }
}
