package com.aiinterview.v2.ai.assistant;

import com.aiinterview.v2.ai.assistant.entity.AssistantPendingAction;
import com.aiinterview.v2.ai.assistant.repository.AssistantPendingActionRepository;
import com.aiinterview.v2.common.api.ApiError;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.common.feign.client.InterviewInternalClient;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/**
 * 高危动作确认服务：create_mock_interview 首轮工具调用经 createPending 落库预览卡片，
 * 用户在确认端点触发 confirm 才真正调用 interview-service 创建面试。
 * 确认执行失败（额度不足/远程错误）落 FAILED 并以 HTTP 200 返回错误详情，供前端卡片内联渲染。
 */
@Service
public class AssistantActionService {

    private static final Logger log = LoggerFactory.getLogger(AssistantActionService.class);

    private final AssistantPendingActionRepository repository;
    private final InterviewInternalClient interviewClient;
    private final ObjectMapper mapper;

    public AssistantActionService(AssistantPendingActionRepository repository,
                                  InterviewInternalClient interviewClient,
                                  ObjectMapper mapper) {
        this.repository = repository;
        this.interviewClient = interviewClient;
        this.mapper = mapper;
    }

    public record ConfirmResult(String actionId, String status, String toolName, JsonNode result, ApiError error) {
    }

    @Transactional
    public AssistantPendingAction createPending(String userId, String sessionId, String toolName,
                                                JsonNode arguments, JsonNode preview) {
        AssistantPendingAction action = AssistantPendingAction.create(UUID.randomUUID().toString(),
                sessionId, userId, toolName,
                arguments == null ? "{}" : arguments.toString(),
                preview == null ? "{}" : preview.toString());
        return repository.save(action);
    }

    @Transactional
    public ConfirmResult confirm(String userId, String sessionId, String actionId) {
        AssistantPendingAction action = repository.findByIdAndSessionIdAndUserId(actionId, sessionId, userId)
                .orElseThrow(() -> BusinessException.notFound("ACTION_NOT_FOUND", "确认动作不存在"));
        if (!action.isPending()) {
            throw BusinessException.conflict("ACTION_NOT_PENDING", "该动作已处理，不能重复确认");
        }
        JsonNode args = parse(action.getArgumentsJson());
        try {
            ApiResponse<InterviewInternalClient.MockInterviewPayload> response = interviewClient.mockCreate(
                    new InterviewInternalClient.MockInterviewCommand(userId,
                            textOrNull(args, "applicationId"), textOrNull(args, "roundId"),
                            textOrNull(args, "scenarioId"), textOrNull(args, "title")));
            if (response == null || !response.success()) {
                ApiError error = response == null
                        ? new ApiError("REMOTE_ERROR", "面试服务返回失败")
                        : response.error();
                return fail(action, error);
            }
            InterviewInternalClient.MockInterviewPayload payload = response.data();
            ObjectNode result = mapper.createObjectNode();
            result.put("ok", true);
            result.put("interviewId", payload == null ? null : payload.interviewId());
            result.put("title", payload == null ? null : payload.title());
            result.put("scenarioId", payload == null ? null : payload.scenarioId());
            result.put("applicationId", payload == null ? null : payload.applicationId());
            result.put("roundId", payload == null ? null : payload.roundId());
            result.put("status", payload == null ? null : payload.status());
            result.put("nextStep", "请在实时面试页使用该 interviewId 发送 start 指令接入面试（/live?interviewId=…）");
            action.markExecuted(result.toString());
            log.info("智能体确认动作执行成功 actionId={} interviewId={}", actionId,
                    payload == null ? null : payload.interviewId());
            return new ConfirmResult(actionId, "EXECUTED", action.getToolName(), result, null);
        } catch (BusinessException e) {
            return fail(action, new ApiError(e.getCode(), e.getMessage()));
        } catch (Exception e) {
            log.warn("智能体确认动作执行异常 actionId={}: {}", actionId, e.getMessage());
            return fail(action, new ApiError("TOOL_EXECUTION_FAILED", String.valueOf(e.getMessage())));
        }
    }

    private ConfirmResult fail(AssistantPendingAction action, ApiError error) {
        ObjectNode result = mapper.createObjectNode();
        result.put("ok", false);
        ObjectNode errorNode = result.putObject("error");
        errorNode.put("code", error.code());
        errorNode.put("message", error.message());
        action.markFailed(result.toString());
        return new ConfirmResult(action.getId(), "FAILED", action.getToolName(), result, error);
    }

    private JsonNode parse(String json) {
        try {
            return mapper.readTree(json == null ? "{}" : json);
        } catch (Exception e) {
            return mapper.createObjectNode();
        }
    }

    private String textOrNull(JsonNode args, String field) {
        JsonNode node = args == null ? null : args.get(field);
        if (node == null || node.isNull()) {
            return null;
        }
        String text = node.asText("").trim();
        return text.isEmpty() ? null : text;
    }
}
