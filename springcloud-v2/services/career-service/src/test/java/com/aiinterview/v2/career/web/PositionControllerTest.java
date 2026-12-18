package com.aiinterview.v2.career.web;

import com.aiinterview.v2.career.dto.CompanyDtos.PositionView;
import com.aiinterview.v2.career.dto.PositionDtos.PositionCommand;
import com.aiinterview.v2.career.service.PositionService;
import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.common.security.UserContext;
import com.aiinterview.v2.common.web.GlobalExceptionHandler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class PositionControllerTest {

    private static final String USER_ID = "u-1";

    private PositionService positionService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        positionService = mock(PositionService.class);
        mockMvc = MockMvcBuilders.standaloneSetup(new PositionController(positionService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        UserContext.set(new UserContext.CurrentUser(USER_ID, "USER"));
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    void 创建职位返回200与视图() throws Exception {
        when(positionService.create(eq(USER_ID), any(PositionCommand.class)))
                .thenReturn(new PositionView("p-1", null, "Java 后端", "JD", null, null, "OPEN", null));

        mockMvc.perform(post("/api/v2/career/positions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"companyId\":null,\"title\":\"Java 后端\",\"jdText\":\"JD\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.title").value("Java 后端"))
                .andExpect(jsonPath("$.data.analysis").doesNotExist());
    }

    @Test
    void 未登录返回401() throws Exception {
        UserContext.clear();
        mockMvc.perform(post("/api/v2/career/positions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"x\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));
    }

    @Test
    void 越权访问返回404() throws Exception {
        when(positionService.get(USER_ID, "p-other"))
                .thenThrow(BusinessException.notFound("POSITION_NOT_FOUND", "职位不存在"));

        mockMvc.perform(get("/api/v2/career/positions/p-other"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("POSITION_NOT_FOUND"));
    }

    @Test
    void analyze成功返回合同三键() throws Exception {
        com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        java.util.Map<String, Object> body = new java.util.LinkedHashMap<>();
        body.put("generated", true);
        body.put("analysis", mapper.createObjectNode().put("positionTitle", "Java 后端"));
        body.put("error", null);
        when(positionService.analyze(eq(USER_ID), eq("p-1"), eq("rid-1"))).thenReturn(body);

        mockMvc.perform(post("/api/v2/career/positions/p-1/analyze")
                        .param("requestId", "rid-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.generated").value(true))
                .andExpect(jsonPath("$.data.analysis.positionTitle").value("Java 后端"))
                .andExpect(jsonPath("$.data.error").doesNotExist());
    }

    @Test
    void analyzeAI失败仍返回200与error() throws Exception {
        java.util.Map<String, Object> body = new java.util.LinkedHashMap<>();
        body.put("generated", false);
        body.put("analysis", null);
        body.put("error", "AI 服务暂不可用，可稍后重试");
        when(positionService.analyze(eq(USER_ID), eq("p-1"), eq("rid-2"))).thenReturn(body);

        mockMvc.perform(post("/api/v2/career/positions/p-1/analyze")
                        .param("requestId", "rid-2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.generated").value(false))
                .andExpect(jsonPath("$.data.analysis").doesNotExist())
                .andExpect(jsonPath("$.data.error").value("AI 服务暂不可用，可稍后重试"));
    }
}
