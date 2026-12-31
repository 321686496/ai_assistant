package com.aiinterview.v2.admin;

import com.aiinterview.v2.admin.client.CareerAdminClient;
import com.aiinterview.v2.admin.client.InterviewAdminClient;
import com.aiinterview.v2.admin.client.PaymentAdminClient;
import com.aiinterview.v2.admin.client.QuestionAdminClient;
import com.aiinterview.v2.admin.client.ReportAdminClient;
import com.aiinterview.v2.admin.client.UserAdminClient;
import com.aiinterview.v2.admin.service.AdminOverviewService;
import com.aiinterview.v2.admin.service.SystemConfigService;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.security.UserContext;
import com.aiinterview.v2.common.web.GlobalExceptionHandler;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AdminQuestionsEndpointTest {

    private QuestionAdminClient questionAdminClient;
    private MockMvc mockMvc;
    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        questionAdminClient = mock(QuestionAdminClient.class);
        AdminController controller = new AdminController(
                mock(UserAdminClient.class),
                mock(InterviewAdminClient.class),
                mock(ReportAdminClient.class),
                mock(PaymentAdminClient.class),
                mock(AdminOverviewService.class),
                mock(SystemConfigService.class),
                mock(CareerAdminClient.class),
                questionAdminClient, mock(com.aiinterview.v2.admin.service.AdminAccessService.class));
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        UserContext.set(new UserContext.CurrentUser("admin-1", "ADMIN"));
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    void 管理员可读题库列表() throws Exception {
        String page = mapper.writeValueAsString(java.util.Map.of(
                "items", java.util.List.of(java.util.Map.of("id", "q-1", "title", "什么是 HashMap", "status", "PUBLISHED")),
                "total", 1, "page", 0, "size", 20));
        when(questionAdminClient.list(null, null, null, null, 0, 20, null, null, null)).thenReturn(ApiResponse.ok(mapper.readTree(page)));

        mockMvc.perform(get("/api/v2/admin/questions"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.items[0].title").value("什么是 HashMap"));
    }

    @Test
    void 管理员可发布与读统计() throws Exception {
        when(questionAdminClient.publish("q-1"))
                .thenReturn(ApiResponse.ok(mapper.readTree("{\"id\":\"q-1\",\"status\":\"PUBLISHED\"}")));
        when(questionAdminClient.stats())
                .thenReturn(ApiResponse.ok(mapper.readTree("{\"total\":10,\"published\":8}")));

        mockMvc.perform(post("/api/v2/admin/questions/q-1/publish"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PUBLISHED"));

        mockMvc.perform(get("/api/v2/admin/questions/stats"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.published").value(8));
    }

    @Test
    void 只读权限不能发布题目或访问其他模块() throws Exception {
        UserContext.set(new UserContext.CurrentUser("reader", "USER", java.util.Set.of(
                com.aiinterview.v2.common.security.AdminPermission.QUESTIONS_READ)));
        when(questionAdminClient.stats()).thenReturn(ApiResponse.ok(mapper.readTree("{\"total\":10}")));

        mockMvc.perform(get("/api/v2/admin/questions/stats")).andExpect(status().isOk());
        mockMvc.perform(post("/api/v2/admin/questions/q-1/publish")).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v2/admin/users")).andExpect(status().isForbidden());
        org.mockito.Mockito.verify(questionAdminClient, org.mockito.Mockito.never()).publish("q-1");
    }

    @Test
    void 非管理员返回403() throws Exception {
        UserContext.set(new UserContext.CurrentUser("u-1", "USER"));

        mockMvc.perform(get("/api/v2/admin/questions"))
                .andExpect(status().isForbidden());
    }
}
