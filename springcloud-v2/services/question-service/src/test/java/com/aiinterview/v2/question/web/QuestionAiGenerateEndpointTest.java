package com.aiinterview.v2.question.web;

import com.aiinterview.v2.common.security.UserContext;
import com.aiinterview.v2.common.web.GlobalExceptionHandler;
import com.aiinterview.v2.question.dto.AiGenerateView;
import com.aiinterview.v2.question.service.AiGenerateService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * AI 生题端点测试：验证 200 + AiGenerateView 形状，AI 失败降级为 generated=false 而非 5xx。
 */
class QuestionAiGenerateEndpointTest {

    private AiGenerateService aiGenerateService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        aiGenerateService = mock(AiGenerateService.class);
        QuestionAiGenerateController controller = new QuestionAiGenerateController(aiGenerateService);
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        UserContext.set(new UserContext.CurrentUser("u-1", "USER"));
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    void ai生题成功返回会话与记录() throws Exception {
        when(aiGenerateService.generate(eq("u-1"), any()))
                .thenReturn(new AiGenerateView(true, "s-1", List.of(), null));

        mockMvc.perform(post("/api/v2/questions/ai-generate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"count\":5,\"types\":[\"CODING\"],\"requestId\":\"rid-1\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.generated").value(true))
                .andExpect(jsonPath("$.data.sessionId").value("s-1"));
    }

    @Test
    void ai生题失败返回generatedFalse而非5xx() throws Exception {
        when(aiGenerateService.generate(eq("u-1"), any()))
                .thenReturn(new AiGenerateView(false, null, List.of(), "AI 服务暂不可用，可稍后重试"));

        mockMvc.perform(post("/api/v2/questions/ai-generate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.generated").value(false))
                .andExpect(jsonPath("$.data.error").isNotEmpty());
    }
}
