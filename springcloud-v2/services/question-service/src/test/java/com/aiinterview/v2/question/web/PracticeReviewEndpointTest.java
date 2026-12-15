package com.aiinterview.v2.question.web;

import com.aiinterview.v2.common.security.UserContext;
import com.aiinterview.v2.common.web.GlobalExceptionHandler;
import com.aiinterview.v2.question.dto.ReviewView;
import com.aiinterview.v2.question.service.ReviewService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 复盘统计端点测试：query 参数透传与 ReviewView 形状序列化。 */
class PracticeReviewEndpointTest {

    private ReviewService reviewService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        reviewService = mock(ReviewService.class);
        PracticeReviewController controller = new PracticeReviewController(reviewService);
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
    void 复盘统计返回聚合视图() throws Exception {
        when(reviewService.review(eq("u-1"), eq("ai_generated"), eq(50)))
                .thenReturn(new ReviewView(List.of(),
                        List.of(new ReviewView.CategoryAccuracy("后端开发", 2, 1, 0.5)),
                        List.of(new ReviewView.SourceBreakdown("AI_GENERATED", 1, 0, 0, 1)),
                        List.of(new ReviewView.WeakTag("Redis", 2))));

        mockMvc.perform(get("/api/v2/questions/practice/review").param("source", "ai_generated"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.categoryAccuracy[0].accuracy").value(0.5))
                .andExpect(jsonPath("$.data.sourceBreakdown[0].source").value("AI_GENERATED"))
                .andExpect(jsonPath("$.data.weakTags[0].tag").value("Redis"));
    }
}
