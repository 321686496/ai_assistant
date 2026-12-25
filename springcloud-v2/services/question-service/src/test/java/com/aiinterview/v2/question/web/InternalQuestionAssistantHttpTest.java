package com.aiinterview.v2.question.web;

import com.aiinterview.v2.common.web.GlobalExceptionHandler;
import com.aiinterview.v2.common.web.InternalAuthFilter;
import com.aiinterview.v2.question.dto.AiGenerateCommand;
import com.aiinterview.v2.question.dto.AiGenerateView;
import com.aiinterview.v2.question.entity.Difficulty;
import com.aiinterview.v2.question.entity.Question;
import com.aiinterview.v2.question.entity.QuestionStatus;
import com.aiinterview.v2.question.entity.QuestionType;
import com.aiinterview.v2.question.service.AiGenerateService;
import com.aiinterview.v2.question.service.QuestionAdminService;
import com.aiinterview.v2.question.service.RecommendService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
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
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 智能体工具后端：内部推荐与内部 AI 生题端点契约（userId 显式归属）。
 * 真实 HTTP 请求验证 InternalAuthFilter 令牌保护、RecommendService/AiGenerateService 调用透传
 * 与 ApiResponse 视图形状（与 common-feign QuestionInternalClient 合同一致）。
 */
@SpringBootTest(classes = InternalQuestionAssistantHttpTest.TestApp.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class InternalQuestionAssistantHttpTest {

    private static final String TOKEN = "assistant-q-test-token";

    @LocalServerPort int port;
    @Autowired ObjectMapper mapper;
    @MockitoBean RecommendService recommendService;
    @MockitoBean AiGenerateService aiGenerateService;
    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void 无令牌拒绝且推荐透传userId() throws Exception {
        Question question = Question.create("q-1", "admin-internal", "什么是 HashMap",
                "HashMap 的底层结构与扩容机制", QuestionType.CONCEPT, "后端开发", Difficulty.MEDIUM,
                List.of("Java"), "数组+链表红黑树", QuestionStatus.PUBLISHED);
        when(recommendService.recommend("u-1", "pos-1", "res-1", 5)).thenReturn(List.of(question));

        assertThat(get("/internal/questions/recommend?userId=u-1&positionId=pos-1&resumeId=res-1&size=5", null)
                .statusCode()).isEqualTo(401);

        HttpResponse<String> ok = get("/internal/questions/recommend?userId=u-1&positionId=pos-1&resumeId=res-1&size=5", TOKEN);
        assertThat(ok.statusCode()).isEqualTo(200);
        JsonNode data = mapper.readTree(ok.body()).path("data");
        assertThat(data.get(0).path("title").asText()).isEqualTo("什么是 HashMap");
        // 内部推荐同样不下发参考答案，避免智能体面向用户提前泄题
        assertThat(data.get(0).path("referenceAnswer").isNull()).isTrue();
        verify(recommendService).recommend("u-1", "pos-1", "res-1", 5);
    }

    @Test
    void 内部生题映射命令并返回AiGenerateView() throws Exception {
        when(aiGenerateService.generate("u-1", new AiGenerateCommand("pos-1", "res-1", 3,
                List.of("CODING"), "req-1")))
                .thenReturn(new AiGenerateView(true, "sess-1", List.of(), null));

        HttpResponse<String> response = post(TOKEN, """
                {"userId":"u-1","requestId":"req-1","positionId":"pos-1","resumeId":"res-1",
                 "count":3,"types":["CODING"]}
                """);
        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode data = mapper.readTree(response.body()).path("data");
        assertThat(data.path("generated").asBoolean()).isTrue();
        assertThat(data.path("sessionId").asText()).isEqualTo("sess-1");
        verify(aiGenerateService).generate("u-1", new AiGenerateCommand("pos-1", "res-1", 3,
                List.of("CODING"), "req-1"));
    }

    @Test
    void 内部生题透传topic主题() throws Exception {
        when(aiGenerateService.generate("u-1", new AiGenerateCommand("pos-1", "res-1", 3,
                List.of("CODING"), "req-2", "Python")))
                .thenReturn(new AiGenerateView(true, "sess-2", List.of(), null));

        HttpResponse<String> response = post(TOKEN, """
                {"userId":"u-1","requestId":"req-2","positionId":"pos-1","resumeId":"res-1",
                 "count":3,"types":["CODING"],"topic":"Python"}
                """);
        assertThat(response.statusCode()).isEqualTo(200);
        verify(aiGenerateService).generate("u-1", new AiGenerateCommand("pos-1", "res-1", 3,
                List.of("CODING"), "req-2", "Python"));
    }

    @Test
    void 缺少userId返回400() throws Exception {
        HttpResponse<String> response = post(TOKEN, """
                {"count":3}
                """);
        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(mapper.readTree(response.body()).path("error").path("code").asText()).isEqualTo("EMPTY_USER_ID");
    }

    private HttpResponse<String> get(String path, String token) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(5)).GET();
        if (token != null) {
            builder.header("X-Internal-Token", token);
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> post(String token, String body) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/internal/questions/ai-generate"))
                .timeout(Duration.ofSeconds(5))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (token != null) {
            builder.header("X-Internal-Token", token);
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    /**
     * 最小切片：只装配内部智能体端点所需的控制器与内部过滤器（与 career 同类 HTTP 用例同构）。
     * 不用整包 ComponentScan——题库其余控制器会连带拉入仓储/JPA 等无关依赖。
     */
    @SpringBootConfiguration
    @ImportAutoConfiguration({ServletWebServerFactoryAutoConfiguration.class, DispatcherServletAutoConfiguration.class,
            WebMvcAutoConfiguration.class, JacksonAutoConfiguration.class, HttpMessageConvertersAutoConfiguration.class})
    static class TestApp {

        @Bean
        InternalAuthFilter internalAuthFilter() {
            return new InternalAuthFilter(TOKEN);
        }

        @Bean
        GlobalExceptionHandler globalExceptionHandler() {
            return new GlobalExceptionHandler();
        }

        @Bean
        QuestionAdminService questionAdminService() {
            return mock(QuestionAdminService.class);
        }

        @Bean
        InternalQuestionController internalQuestionController(QuestionAdminService questionAdminService,
                                                              RecommendService recommendService,
                                                              AiGenerateService aiGenerateService) {
            return new InternalQuestionController(questionAdminService, recommendService, aiGenerateService);
        }
    }
}
