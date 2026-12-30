package com.aiinterview.v2.admin;

import com.aiinterview.v2.admin.client.CareerAdminClient;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.security.UserContext;
import com.aiinterview.v2.common.web.GlobalExceptionHandler;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AdminCompaniesEndpointTest {

    private CareerAdminClient careerAdminClient;
    private MockMvc mockMvc;
    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        careerAdminClient = mock(CareerAdminClient.class);
        mockMvc = MockMvcBuilders.standaloneSetup(new AdminCompaniesController(careerAdminClient))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        UserContext.set(new UserContext.CurrentUser("admin-1", "ADMIN"));
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    void 管理员可读取公共公司列表() throws Exception {
        when(careerAdminClient.globalCompanies())
                .thenReturn(ApiResponse.ok(mapper.readTree("[{\"id\":\"g-1\",\"name\":\"字节跳动\",\"global\":true}]")));

        mockMvc.perform(get("/api/v2/admin/companies"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].name").value("字节跳动"))
                .andExpect(jsonPath("$.data[0].global").value(true));
    }

    @Test
    void 管理员可添加与删除公共公司() throws Exception {
        when(careerAdminClient.createGlobalCompany(any()))
                .thenReturn(ApiResponse.ok(mapper.readTree("{\"id\":\"g-2\",\"name\":\"腾讯\",\"global\":true}")));
        when(careerAdminClient.deleteGlobalCompany("g-2"))
                .thenReturn(ApiResponse.ok(Map.of("ok", true)));

        mockMvc.perform(post("/api/v2/admin/companies")
                        .contentType("application/json")
                        .content("{\"name\":\"腾讯\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("腾讯"));

        mockMvc.perform(delete("/api/v2/admin/companies/g-2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.ok").value(true));
    }

    @Test
    void 非管理员返回403() throws Exception {
        UserContext.set(new UserContext.CurrentUser("u-1", "USER"));

        mockMvc.perform(get("/api/v2/admin/companies"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v2/admin/companies")
                        .contentType("application/json")
                        .content("{\"name\":\"腾讯\"}"))
                .andExpect(status().isForbidden());
    }
}
