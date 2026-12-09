package com.aiinterview.v2.auth.controller;

import com.aiinterview.v2.auth.dto.AuthResponse;
import com.aiinterview.v2.auth.dto.UserView;
import com.aiinterview.v2.auth.service.AuthService;
import com.aiinterview.v2.common.security.UserContext;
import com.aiinterview.v2.common.web.CommonWebAutoConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(AuthController.class)
@Import(CommonWebAutoConfiguration.class)
class AuthControllerTest {

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private AuthService authService;

    @AfterEach
    void clearContext() {
        UserContext.clear();
    }

    @Test
    void registersUser() throws Exception {
        when(authService.register(anyString(), anyString(), anyString()))
                .thenReturn(new AuthResponse("token-value", UserView.basic("1", "alice@example.com", "Alice", "USER")));

        mvc.perform(post("/api/v2/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"alice@example.com\",\"password\":\"password123\",\"nickname\":\"Alice\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.accessToken").value("token-value"))
                .andExpect(jsonPath("$.data.user.email").value("alice@example.com"));
    }

    @Test
    void rejectsShortPassword() throws Exception {
        mvc.perform(post("/api/v2/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"bad@example.com\",\"password\":\"short\",\"nickname\":\"A\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));
    }

    @Test
    void rejectsBadCredentials() throws Exception {
        when(authService.login(anyString(), anyString()))
                .thenThrow(com.aiinterview.v2.common.error.BusinessException.unauthorized("邮箱或密码不正确"));

        mvc.perform(post("/api/v2/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"unknown@example.com\",\"password\":\"password123\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));
    }

    @Test
    void returnsCurrentUser() throws Exception {
        UserContext.set(new UserContext.CurrentUser("1", "USER"));
        when(authService.profile("1")).thenReturn(UserView.basic("1", "alice@example.com", "Alice", "USER"));

        mvc.perform(get("/api/v2/auth/me"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.email").value("alice@example.com"));
    }
}
