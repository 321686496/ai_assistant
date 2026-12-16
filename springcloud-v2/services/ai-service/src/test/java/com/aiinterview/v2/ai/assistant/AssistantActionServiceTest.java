package com.aiinterview.v2.ai.assistant;

import com.aiinterview.v2.ai.assistant.entity.AssistantPendingAction;
import com.aiinterview.v2.ai.assistant.repository.AssistantPendingActionRepository;
import com.aiinterview.v2.common.api.ApiError;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.common.feign.client.InterviewInternalClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 高危确认流：pending 创建、状态机、确认执行与失败语义（额度不足 → FAILED 而非 5xx）。 */
class AssistantActionServiceTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private AssistantPendingActionRepository repository;
    private InterviewInternalClient interviewClient;
    private AssistantActionService service;
    private AssistantPendingAction action;

    @BeforeEach
    void setUp() {
        repository = mock(AssistantPendingActionRepository.class);
        interviewClient = mock(InterviewInternalClient.class);
        service = new AssistantActionService(repository, interviewClient, MAPPER);
        action = AssistantPendingAction.create("pa-1", "s-1", "u-1", "create_mock_interview",
                "{\"applicationId\":\"app-1\",\"roundId\":\"round-1\",\"title\":\"模拟面试\"}",
                "{\"type\":\"create_mock_interview\"}");
        when(repository.findByIdAndSessionIdAndUserId("pa-1", "s-1", "u-1")).thenReturn(Optional.of(action));
        when(repository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void createPending生成UUID并保留参数与预览() throws Exception {
        AssistantPendingAction created = service.createPending("u-1", "s-1", "create_mock_interview",
                MAPPER.readTree("{\"applicationId\":\"app-1\"}"), MAPPER.readTree("{\"type\":\"create_mock_interview\"}"));
        assertThat(created.getId()).isNotBlank();
        assertThat(created.getStatus()).isEqualTo("PENDING");
        assertThat(created.getArgumentsJson()).contains("app-1");
        assertThat(created.getPreviewJson()).contains("create_mock_interview");
    }

    @Test
    void 确认执行成功返回EXECUTED与面试payload() throws Exception {
        when(interviewClient.mockCreate(new InterviewInternalClient.MockInterviewCommand(
                "u-1", "app-1", "round-1", null, "模拟面试")))
                .thenReturn(ApiResponse.ok(new InterviewInternalClient.MockInterviewPayload(
                        "i-1", "模拟面试", "", "app-1", "round-1", "LIVE")));

        AssistantActionService.ConfirmResult result = service.confirm("u-1", "s-1", "pa-1");

        assertThat(result.status()).isEqualTo("EXECUTED");
        assertThat(result.error()).isNull();
        assertThat(result.result().path("ok").asBoolean()).isTrue();
        assertThat(result.result().path("interviewId").asText()).isEqualTo("i-1");
        assertThat(result.result().path("nextStep").asText()).contains("/live");
        assertThat(action.getStatus()).isEqualTo("EXECUTED");
    }

    @Test
    void 额度不足确认返回FAILED而非抛5xx() {
        when(interviewClient.mockCreate(any())).thenThrow(
                new BusinessException(402, "INSUFFICIENT_QUOTA", "可用额度不足"));

        AssistantActionService.ConfirmResult result = service.confirm("u-1", "s-1", "pa-1");

        assertThat(result.status()).isEqualTo("FAILED");
        assertThat(result.error().code()).isEqualTo("INSUFFICIENT_QUOTA");
        assertThat(result.result().path("ok").asBoolean()).isFalse();
        assertThat(action.getStatus()).isEqualTo("FAILED");
    }

    @Test
    void 远程失败信封映射为FAILED() {
        when(interviewClient.mockCreate(any())).thenReturn(
                new ApiResponse<>(false, null, new ApiError("REMOTE_ERROR", "面试服务返回失败")));

        AssistantActionService.ConfirmResult result = service.confirm("u-1", "s-1", "pa-1");

        assertThat(result.status()).isEqualTo("FAILED");
        assertThat(result.error().code()).isEqualTo("REMOTE_ERROR");
    }

    @Test
    void 不存在或非PENDING拒绝确认() {
        assertThatThrownBy(() -> service.confirm("u-1", "s-1", "missing"))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo("ACTION_NOT_FOUND"));

        action.markExecuted("{}");
        assertThatThrownBy(() -> service.confirm("u-1", "s-1", "pa-1"))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo("ACTION_NOT_PENDING"));
    }

    @Test
    void 越权会话视为不存在() {
        assertThatThrownBy(() -> service.confirm("u-1", "s-other", "pa-1"))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo("ACTION_NOT_FOUND"));
        Mockito.verify(repository).findByIdAndSessionIdAndUserId(eq("pa-1"), eq("s-other"), eq("u-1"));
    }
}
