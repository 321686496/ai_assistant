package com.aiinterview.v2.admin;

import com.aiinterview.v2.admin.client.CareerAdminClient;
import com.aiinterview.v2.admin.client.QuestionAdminClient;
import com.aiinterview.v2.admin.service.AdminOverviewService;
import com.aiinterview.v2.admin.service.SystemConfigService;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.security.UserContext;
import com.aiinterview.v2.common.web.GlobalExceptionHandler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Map;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class CareerStatsEndpointTest {

    private CareerAdminClient careerAdminClient;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        careerAdminClient = mock(CareerAdminClient.class);
        AdminController controller = new AdminController(
                mock(com.aiinterview.v2.admin.client.UserAdminClient.class),
                mock(com.aiinterview.v2.admin.client.InterviewAdminClient.class),
                mock(com.aiinterview.v2.admin.client.ReportAdminClient.class),
                mock(com.aiinterview.v2.admin.client.PaymentAdminClient.class),
                mock(AdminOverviewService.class),
                mock(SystemConfigService.class),
                careerAdminClient,
                mock(QuestionAdminClient.class), mock(com.aiinterview.v2.admin.service.AdminAccessService.class));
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
    void 管理员可读管道统计() throws Exception {
        when(careerAdminClient.stats()).thenReturn(ApiResponse.ok(Map.of(
                "applicationStatusCounts", Map.of("WISHLIST", 2),
                "totalApplications", 3)));

        mockMvc.perform(get("/api/v2/admin/career/stats"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalApplications").value(3))
                .andExpect(jsonPath("$.data.applicationStatusCounts.WISHLIST").value(2));
    }

    @Test
    void 非管理员返回403() throws Exception {
        UserContext.set(new UserContext.CurrentUser("u-1", "USER"));

        mockMvc.perform(get("/api/v2/admin/career/stats"))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v2/admin/statistics/trends"))
                .andExpect(status().isForbidden());
    }

    @Test
    void 下游不可用返回availableFalse() throws Exception {
        when(careerAdminClient.stats()).thenThrow(new RuntimeException("connection refused"));

        mockMvc.perform(get("/api/v2/admin/career/stats"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.available").value(false));
    }
}
