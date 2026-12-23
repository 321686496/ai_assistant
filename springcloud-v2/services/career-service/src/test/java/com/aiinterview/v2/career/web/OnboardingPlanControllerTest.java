package com.aiinterview.v2.career.web;

import com.aiinterview.v2.career.dto.OnboardingPlanDtos.OnboardingPlanView;
import com.aiinterview.v2.career.service.OnboardingPlanService;
import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.common.security.UserContext;
import com.aiinterview.v2.common.web.GlobalExceptionHandler;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class OnboardingPlanControllerTest {

    private static final String USER_ID = "u-1";

    private OnboardingPlanService planService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        planService = mock(OnboardingPlanService.class);
        mockMvc = MockMvcBuilders.standaloneSetup(new OnboardingPlanController(planService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        UserContext.set(new UserContext.CurrentUser(USER_ID, "USER"));
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    void generate成功返回generatedTrue与plan() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        OnboardingPlanView view = new OnboardingPlanView("op-1", "a-1",
                mapper.createArrayNode().add("办工牌"), mapper.createObjectNode(), Instant.now(), Instant.now());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("generated", true);
        body.put("plan", view);
        body.put("error", null);
        when(planService.generateForApplication(eq(USER_ID), eq("a-1"), eq("rid-1"))).thenReturn(body);

        mockMvc.perform(post("/api/v2/career/onboarding-plans/a-1/generate")
                        .param("requestId", "rid-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.generated").value(true))
                .andExpect(jsonPath("$.data.plan.applicationId").value("a-1"))
                .andExpect(jsonPath("$.data.plan.checklist[0]").value("办工牌"))
                .andExpect(jsonPath("$.data.error").doesNotExist());
    }

    @Test
    void generateAI降级仍返回200与error() throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("generated", false);
        body.put("plan", null);
        body.put("error", "AI 服务暂不可用，可稍后重试");
        when(planService.generateForApplication(eq(USER_ID), eq("a-2"), eq((String) null))).thenReturn(body);

        mockMvc.perform(post("/api/v2/career/onboarding-plans/a-2/generate"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.generated").value(false))
                .andExpect(jsonPath("$.data.plan").doesNotExist())
                .andExpect(jsonPath("$.data.error").value("AI 服务暂不可用，可稍后重试"));
    }

    @Test
    void generate申请不存在返回404() throws Exception {
        when(planService.generateForApplication(USER_ID, "a-404", null))
                .thenThrow(BusinessException.notFound("APPLICATION_NOT_FOUND", "申请不存在"));

        mockMvc.perform(post("/api/v2/career/onboarding-plans/a-404/generate"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("APPLICATION_NOT_FOUND"));
    }
}
