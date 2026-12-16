package com.aiinterview.v2.question.web;

import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.common.security.UserContext;
import com.aiinterview.v2.common.web.GlobalExceptionHandler;
import com.aiinterview.v2.question.dto.QuestionCommand;
import com.aiinterview.v2.question.dto.QuestionPageView;
import com.aiinterview.v2.question.dto.QuestionStatsView;
import com.aiinterview.v2.question.dto.QuestionView;
import com.aiinterview.v2.question.entity.Difficulty;
import com.aiinterview.v2.question.entity.Question;
import com.aiinterview.v2.question.entity.QuestionStatus;
import com.aiinterview.v2.question.entity.QuestionType;
import com.aiinterview.v2.question.service.AiGenerateService;
import com.aiinterview.v2.question.service.QuestionAdminService;
import com.aiinterview.v2.question.service.RecommendService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 题库管理端接口测试：MockMvc standalone + GlobalExceptionHandler，验证 requireAdmin 鉴权、
 * 请求体校验、查询参数解析与 ApiResponse 视图形状（Produces 第 4 节管理端合同）。
 */
class QuestionAdminEndpointTest {

    private QuestionAdminService questionAdminService;
    private MockMvc mockMvc;
    private MockMvc internalMockMvc;

    @BeforeEach
    void setUp() {
        questionAdminService = mock(QuestionAdminService.class);
        mockMvc = MockMvcBuilders.standaloneSetup(new QuestionBankController(questionAdminService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        internalMockMvc = MockMvcBuilders.standaloneSetup(new InternalQuestionController(questionAdminService,
                        mock(RecommendService.class), mock(AiGenerateService.class)))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        UserContext.set(new UserContext.CurrentUser("admin-1", "ADMIN"));
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    void 管理员可创建题目() throws Exception {
        Question question = Question.create("q-1", "admin-1", "什么是 HashMap", "描述底层结构",
                QuestionType.CONCEPT, "后端开发", Difficulty.MEDIUM,
                List.of("Java", "集合"), "数组+链表", QuestionStatus.PUBLISHED);
        when(questionAdminService.create(eq("admin-1"), any(QuestionCommand.class)))
                .thenReturn(QuestionView.from(question, true));

        mockMvc.perform(post("/api/v2/questions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"title":"什么是 HashMap","content":"描述底层结构","type":"CONCEPT","category":"后端开发","difficulty":"MEDIUM","tags":["Java","集合"],"referenceAnswer":"数组+链表","status":"PUBLISHED"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.title").value("什么是 HashMap"))
                .andExpect(jsonPath("$.data.tags[0]").value("Java"))
                .andExpect(jsonPath("$.data.status").value("PUBLISHED"));
    }

    @Test
    void 非管理员创建返回403() throws Exception {
        UserContext.set(new UserContext.CurrentUser("u-1", "USER"));
        mockMvc.perform(post("/api/v2/questions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"t\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void 管理员可发布与下架() throws Exception {
        Question question = Question.create("q-1", "admin-1", "t", "",
                QuestionType.CONCEPT, "", Difficulty.MEDIUM, List.of(), "", QuestionStatus.DRAFT);
        question.publish();
        when(questionAdminService.publish("q-1")).thenReturn(QuestionView.from(question, true));
        mockMvc.perform(post("/api/v2/questions/q-1/publish"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PUBLISHED"));

        question.disable();
        when(questionAdminService.disable("q-1")).thenReturn(QuestionView.from(question, true));
        mockMvc.perform(post("/api/v2/questions/q-1/disable"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("DISABLED"));
    }

    @Test
    void 标题为空返回400校验错误() throws Exception {
        mockMvc.perform(post("/api/v2/questions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"  \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));
    }

    @Test
    void 列表按状态类型筛选并透传分页() throws Exception {
        when(questionAdminService.list(eq(QuestionStatus.PUBLISHED), eq(QuestionType.CODING),
                isNull(), eq("Redis"), eq(1), eq(5)))
                .thenReturn(new QuestionPageView(List.of(), 0L, 1, 5));
        mockMvc.perform(get("/api/v2/questions")
                        .param("status", "published").param("type", "coding")
                        .param("keyword", "Redis").param("page", "1").param("size", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items").isArray())
                .andExpect(jsonPath("$.data.page").value(1))
                .andExpect(jsonPath("$.data.size").value(5));
    }

    @Test
    void 列表非法类型返回400() throws Exception {
        mockMvc.perform(get("/api/v2/questions").param("type", "WRONG_TYPE"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_TYPE"));
    }

    @Test
    void 更新与删除题目() throws Exception {
        Question question = Question.create("q-1", "admin-1", "新标题", "",
                QuestionType.CONCEPT, "", Difficulty.MEDIUM, List.of(), "", QuestionStatus.DRAFT);
        when(questionAdminService.update(eq("q-1"), any(QuestionCommand.class)))
                .thenReturn(QuestionView.from(question, true));
        mockMvc.perform(patch("/api/v2/questions/q-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"新标题\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.title").value("新标题"));

        mockMvc.perform(delete("/api/v2/questions/q-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.ok").value(true));
    }

    @Test
    void 题目不存在按404处理() throws Exception {
        when(questionAdminService.get("q-x"))
                .thenThrow(BusinessException.notFound("QUESTION_NOT_FOUND", "题目不存在或已删除"));
        mockMvc.perform(get("/api/v2/questions/q-x"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("QUESTION_NOT_FOUND"));
    }

    @Test
    void 管理员可查看题库统计() throws Exception {
        when(questionAdminService.stats()).thenReturn(new QuestionStatsView(8L, 2L, 5L, 1L,
                Map.of("CONCEPT", 3L, "CODING", 5L), Map.of("后端开发", 6L, "未分类", 2L)));
        mockMvc.perform(get("/api/v2/questions/stats"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(8))
                .andExpect(jsonPath("$.data.published").value(5))
                .andExpect(jsonPath("$.data.byType.CONCEPT").value(3))
                .andExpect(jsonPath("$.data.byCategory['未分类']").value(2));
    }

    @Test
    void 内部接口无需身份上下文即可读写() throws Exception {
        UserContext.clear();
        Question question = Question.create("q-1", "admin-internal", "内部题", "",
                QuestionType.PROJECT, "", Difficulty.EASY, List.of(), "答案", QuestionStatus.DRAFT);
        when(questionAdminService.create(eq("admin-internal"), any(QuestionCommand.class)))
                .thenReturn(QuestionView.from(question, true));
        when(questionAdminService.get("q-1")).thenReturn(QuestionView.from(question, true));
        when(questionAdminService.stats()).thenReturn(new QuestionStatsView(1L, 1L, 0L, 0L,
                Map.of("PROJECT", 1L), Map.of("未分类", 1L)));

        internalMockMvc.perform(post("/internal/questions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"内部题\",\"type\":\"PROJECT\",\"difficulty\":\"EASY\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value("q-1"))
                .andExpect(jsonPath("$.data.referenceAnswer").value("答案"));
        internalMockMvc.perform(get("/internal/questions/stats"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.draft").value(1));
        internalMockMvc.perform(get("/internal/questions/q-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.title").value("内部题"))
                .andExpect(jsonPath("$.data.status").value("DRAFT"));
    }
}
