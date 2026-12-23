package com.aiinterview.v2.career.web;

import com.aiinterview.v2.career.service.CareerQueryService;
import com.aiinterview.v2.career.service.RoundService;
import com.aiinterview.v2.common.web.GlobalExceptionHandler;
import com.aiinterview.v2.common.web.InternalAuthFilter;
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
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 申请摘要内部端点：内部令牌保护 + userId 显式归属 + 序列化键序（智能体 Feign 合同）。
 */
@SpringBootTest(classes = InternalApplicationSummariesHttpTest.TestApp.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class InternalApplicationSummariesHttpTest {

    private static final String TOKEN = "summaries-test-token";

    @LocalServerPort int port;
    @Autowired ObjectMapper mapper;
    @MockitoBean CareerQueryService queryService;
    @MockitoBean RoundService roundService;
    private final HttpClient http = HttpClient.newHttpClient();

    private static Map<String, Object> summary(String id, String status, String company, String title,
                                              Instant updatedAt, int roundCount,
                                              String nextType, Instant nextAt) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("id", id);
        payload.put("status", status);
        payload.put("companyName", company);
        payload.put("positionTitle", title);
        payload.put("updatedAt", updatedAt);
        payload.put("roundCount", roundCount);
        payload.put("nextRoundType", nextType);
        payload.put("nextRoundScheduledAt", nextAt);
        return payload;
    }

    @Test
    void 无令牌拒绝且携带userId查询摘要() throws Exception {
        when(queryService.applicationSummaries("u-1")).thenReturn(List.of(
                summary("app-1", "INTERVIEWING", "字节跳动", "Java 后端",
                        Instant.parse("2026-12-14T00:00:00Z"), 2, "TECH1",
                        Instant.parse("2026-12-20T14:00:00Z")),
                summary("app-2", "WISHLIST", null, null,
                        Instant.parse("2026-12-13T00:00:00Z"), 0, null, null)));

        HttpResponse<String> denied = get("/internal/career/application-summaries?userId=u-1", null);
        assertThat(denied.statusCode()).isEqualTo(401);

        HttpResponse<String> ok = get("/internal/career/application-summaries?userId=u-1", TOKEN);
        assertThat(ok.statusCode()).isEqualTo(200);
        JsonNode body = mapper.readTree(ok.body());
        assertThat(body.at("/success").asBoolean()).isTrue();
        JsonNode data = body.at("/data");
        assertThat(data.isArray()).isTrue();
        assertThat(data).hasSize(2);
        assertThat(data.get(0).at("/id").asText()).isEqualTo("app-1");
        assertThat(data.get(0).at("/companyName").asText()).isEqualTo("字节跳动");
        assertThat(data.get(0).at("/roundCount").asInt()).isEqualTo(2);
        assertThat(data.get(0).at("/nextRoundType").asText()).isEqualTo("TECH1");
        // 键序与 Feign 记录组件一致，可空字段键必须存在（null 而非缺键）
        assertThat(fieldNames(data.get(0))).containsExactly("id", "status", "companyName", "positionTitle",
                "updatedAt", "roundCount", "nextRoundType", "nextRoundScheduledAt");
        assertThat(data.get(1).at("/companyName").isNull()).isTrue();
        assertThat(data.get(1).at("/nextRoundScheduledAt").isNull()).isTrue();
        assertThat(data.get(1).at("/roundCount").asInt()).isZero();
        verify(queryService).applicationSummaries("u-1");
    }

    @Test
    void 缺少userId返回400而非500() throws Exception {
        HttpResponse<String> response = get("/internal/career/application-summaries", TOKEN);
        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(mapper.readTree(response.body()).at("/error/code").asText()).isEqualTo("USER_REQUIRED");
    }

    private List<String> fieldNames(JsonNode node) {
        List<String> names = new java.util.ArrayList<>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }

    private HttpResponse<String> get(String path, String token) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(5)).GET();
        if (token != null) {
            builder.header("X-Internal-Token", token);
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    /**
     * 最小切片：只装配申请摘要端点所需的控制器与内部过滤器，
     * CareerQueryService 用 mock 隔离仓储依赖（与 InternalCareerControllerTest 同构）。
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
        InternalCareerController internalCareerController(CareerQueryService queryService,
                                                         RoundService roundService) {
            return new InternalCareerController(queryService, roundService);
        }
    }
}
