package com.aiinterview.v2.interview.web;

import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.common.web.GlobalExceptionHandler;
import com.aiinterview.v2.common.web.InternalAuthFilter;
import com.aiinterview.v2.interview.repository.InterviewRepository;
import com.aiinterview.v2.interview.service.InterviewService;
import com.aiinterview.v2.interview.service.ScenarioService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.http.HttpMessageConvertersAutoConfiguration;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.DispatcherServletAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.ServletWebServerFactoryAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.WebMvcAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * mock-create 内部端点契约：内部令牌保护、场景校验、委托 InterviewService.mockCreate。
 * 与 common-feign InterviewInternalClient（path=/internal/interviews + /mock-create）合同一致。
 */
@SpringBootTest(classes = InternalMockCreateHttpTest.MockCreateTestApp.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class InternalMockCreateHttpTest {

    private static final String TOKEN = "mock-create-test-token";

    @LocalServerPort int port;
    @Autowired ObjectMapper mapper;
    @MockitoBean InterviewService interviewService;
    @MockitoBean ScenarioService scenarioService;
    @MockitoBean InterviewRepository interviewRepository;
    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void 无令牌拒绝且成功创建返回payload() throws Exception {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("interviewId", "i-1");
        payload.put("title", "模拟面试");
        payload.put("scenarioId", "s-1");
        payload.put("applicationId", "app-1");
        payload.put("roundId", "round-1");
        payload.put("status", "LIVE");
        when(interviewService.mockCreate(any())).thenReturn(payload);
        when(scenarioService.activeQuestions("s-1")).thenReturn(List.of());

        assertThat(post(null, """
                {"userId":"u-1","scenarioId":"s-1","applicationId":"app-1","roundId":"round-1","title":"模拟面试"}
                """).statusCode()).isEqualTo(401);

        HttpResponse<String> ok = post(TOKEN, """
                {"userId":"u-1","scenarioId":"s-1","applicationId":"app-1","roundId":"round-1","title":"模拟面试"}
                """);
        assertThat(ok.statusCode()).isEqualTo(200);
        JsonNode data = mapper.readTree(ok.body()).path("data");
        assertThat(data.path("interviewId").asText()).isEqualTo("i-1");
        assertThat(data.path("status").asText()).isEqualTo("LIVE");
        verify(interviewService).mockCreate(any());
    }

    @Test
    void 场景无效返回400() throws Exception {
        when(scenarioService.activeQuestions("bad"))
                .thenThrow(BusinessException.notFound("SCENARIO_NOT_FOUND", "模拟面试场景不存在或已下架"));

        HttpResponse<String> response = post(TOKEN, """
                {"userId":"u-1","scenarioId":"bad"}
                """);
        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(mapper.readTree(response.body()).path("error").path("code").asText()).isEqualTo("SCENARIO_NOT_ACTIVE");
    }

    private HttpResponse<String> post(String token, String body) throws Exception {
        HttpRequest.Builder builder = HttpRequest
                .newBuilder(URI.create("http://localhost:" + port + "/internal/interviews/mock-create"))
                .timeout(Duration.ofSeconds(5))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (token != null) {
            builder.header("X-Internal-Token", token);
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    /**
     * 最小切片：只装配 mock-create 所需的控制器、内部过滤器与异常处理器（与 career/question 同类 HTTP 用例同构）。
     * 刻意不加 @Configuration / @SpringBootConfiguration 刻板注解：同包既有 InternalInterviewLinkHttpTest
     * 使用 @ComponentScan 扫描本包，带刻板注解的内嵌类会被其上下文重复注册 internalAuthFilter 而启动失败；
     * 通过 @SpringBootTest(classes=...) 显式登记的 lite configuration 依然能生效。
     */
    @ImportAutoConfiguration({ServletWebServerFactoryAutoConfiguration.class, DispatcherServletAutoConfiguration.class,
            WebMvcAutoConfiguration.class, JacksonAutoConfiguration.class, HttpMessageConvertersAutoConfiguration.class})
    static class MockCreateTestApp {

        @Bean
        InternalAuthFilter internalAuthFilter() {
            return new InternalAuthFilter(TOKEN);
        }

        @Bean
        GlobalExceptionHandler globalExceptionHandler() {
            return new GlobalExceptionHandler();
        }

        @Bean
        InternalInterviewController internalInterviewController(InterviewService interviewService,
                                                               ScenarioService scenarioService,
                                                               InterviewRepository interviewRepository) {
            return new InternalInterviewController(interviewService, scenarioService, interviewRepository);
        }
    }
}
