package com.aiinterview.v2.ai.assistant;

import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.common.security.UserContext;
import com.aiinterview.v2.common.web.GlobalExceptionHandler;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 对外 HTTP 契约：ApiResponse 信封、鉴权、404/409 错误码与确认动作投影。 */
class AssistantControllerHttpTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private AssistantSessionService sessions;
    private AssistantActionService actions;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        sessions = mock(AssistantSessionService.class);
        actions = mock(AssistantActionService.class);
        mvc = MockMvcBuilders.standaloneSetup(new AssistantController(sessions, actions))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        UserContext.set(new UserContext.CurrentUser("u-1", "USER"));
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    void 创建与会话列表返回ApiResponse信封() throws Exception {
        when(sessions.create("u-1", null)).thenReturn(
                new AssistantSessionService.SessionView("s-1", "新的对话", null, null));
        when(sessions.list("u-1")).thenReturn(List.of(
                new AssistantSessionService.SessionView("s-1", "新的对话", null, null)));

        mvc.perform(post("/api/v2/ai/assistant/sessions").contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.id").value("s-1"))
                .andExpect(jsonPath("$.data.title").value("新的对话"));

        mvc.perform(get("/api/v2/ai/assistant/sessions"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").value("s-1"));
    }

    @Test
    void 发消息请求校验与响应形状() throws Exception {
        AssistantSessionService.SessionView sessionView =
                new AssistantSessionService.SessionView("s-1", "我的申请进展如何", null, null);
        AssistantSessionService.MessageView userView =
                new AssistantSessionService.MessageView("m-1", "user", "我的申请进展如何", null, null);
        AssistantSessionService.MessageView assistantView;
        JsonNode toolCalls = MAPPER.readTree("{\"rounds\":1,\"calls\":[]}");
        assistantView = new AssistantSessionService.MessageView("m-2", "assistant", "当前 INTERVIEWING",
                toolCalls, null);
        when(sessions.send("u-1", "s-1", "req-1", "我的申请进展如何")).thenReturn(
                new AssistantSessionService.SendMessageView(sessionView, userView, assistantView));

        mvc.perform(post("/api/v2/ai/assistant/sessions/s-1/messages")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"requestId\":\"req-1\",\"content\":\"我的申请进展如何\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.session.id").value("s-1"))
                .andExpect(jsonPath("$.data.userMessage.toolCalls").doesNotExist())
                .andExpect(jsonPath("$.data.assistantMessage.toolCalls.rounds").value(1));

        mvc.perform(post("/api/v2/ai/assistant/sessions/s-1/messages")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"缺少requestId\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void 他人会话返回404错误码信封() throws Exception {
        when(sessions.messages("u-1", "s-other"))
                .thenThrow(BusinessException.notFound("SESSION_NOT_FOUND", "会话不存在"));

        mvc.perform(get("/api/v2/ai/assistant/sessions/s-other/messages"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("SESSION_NOT_FOUND"));
    }

    @Test
    void 确认端点投影ConfirmResult且重复确认返回409() throws Exception {
        JsonNode result = MAPPER.readTree("{\"ok\":true,\"interviewId\":\"i-1\"}");
        when(actions.confirm("u-1", "s-1", "pa-1")).thenReturn(
                new AssistantActionService.ConfirmResult("pa-1", "EXECUTED", "create_mock_interview",
                        result, null));

        mvc.perform(post("/api/v2/ai/assistant/sessions/s-1/actions/pa-1/confirm"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("EXECUTED"))
                .andExpect(jsonPath("$.data.toolName").value("create_mock_interview"))
                .andExpect(jsonPath("$.data.result.interviewId").value("i-1"))
                .andExpect(jsonPath("$.data.error").doesNotExist());

        when(actions.confirm("u-1", "s-1", "pa-2"))
                .thenThrow(BusinessException.conflict("ACTION_NOT_PENDING", "该动作已处理，不能重复确认"));
        mvc.perform(post("/api/v2/ai/assistant/sessions/s-1/actions/pa-2/confirm"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("ACTION_NOT_PENDING"));
    }
}
