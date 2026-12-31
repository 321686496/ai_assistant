package com.aiinterview.v2.question.web;

import com.aiinterview.v2.common.security.UserContext;
import com.aiinterview.v2.common.web.GlobalExceptionHandler;
import com.aiinterview.v2.question.dto.PracticeRecordView;
import com.aiinterview.v2.question.dto.PracticeSessionCreateCommand;
import com.aiinterview.v2.question.dto.PracticeSessionView;
import com.aiinterview.v2.question.service.PracticeSessionService;
import com.aiinterview.v2.question.service.RecommendService;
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
 * 刷题会话端点测试：验证会话创建响应形状（records/referenceAnswer 不下发）与未登录 401。
 */
class PracticeSessionEndpointTest {

    private PracticeSessionService practiceSessionService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        practiceSessionService = mock(PracticeSessionService.class);
        RecommendService recommendService = mock(RecommendService.class);
        QuestionPracticeController controller = new QuestionPracticeController(recommendService, practiceSessionService);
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
    void 创建刷题会话返回会话视图() throws Exception {
        when(practiceSessionService.create(eq("u-1"), any(PracticeSessionCreateCommand.class)))
                .thenReturn(new PracticeSessionView("s-1", "BANK_RECOMMEND", "ONGOING", null,
                        java.time.Instant.now(), null,
                        List.of(new PracticeRecordView("r-1", "s-1", "q-1",
                                null, "题目", "内容", "CODING", "MEDIUM", List.of("Java"), null,
                                "", null, null, false, null, false, "UNANSWERED")), "AFTER_FINISH"));

        mockMvc.perform(post("/api/v2/questions/practice-sessions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"source\":\"BANK_RECOMMEND\",\"size\":5,\"gradingMode\":\"AFTER_FINISH\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value("s-1"))
                .andExpect(jsonPath("$.data.status").value("ONGOING"))
                .andExpect(jsonPath("$.data.gradingMode").value("AFTER_FINISH"))
                .andExpect(jsonPath("$.data.records[0].gradingStatus").value("UNANSWERED"))
                .andExpect(jsonPath("$.data.records[0].questionId").value("q-1"))
                .andExpect(jsonPath("$.data.records[0].referenceAnswer").value(org.hamcrest.Matchers.nullValue()));
    }

    @Test
    void 未登录创建会话返回401() throws Exception {
        UserContext.clear();
        mockMvc.perform(post("/api/v2/questions/practice-sessions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isUnauthorized());
    }
}
