package com.aiinterview.v2.ai.assistant;

import com.aiinterview.v2.ai.assistant.AgentToolRegistry.CustomToolConfig;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/** 自定义 HTTP 工具执行器：占位符渲染、请求头注入、成功回填与异常转文本。 */
class CustomToolExecutorTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private final CustomToolExecutor executor = new CustomToolExecutor(MAPPER);
    private HttpServer server;
    private String baseUrl;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stopServer() {
        if (server != null) server.stop(0);
    }

    @Test
    void getUrl占位符与请求头注入并回填响应() {
        AtomicReference<String> seenAuth = new AtomicReference<>();
        AtomicReference<String> seenUser = new AtomicReference<>();
        server.createContext("/search", exchange -> {
            seenAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            seenUser.set(exchange.getRequestHeaders().getFirst("X-AI-User-Id"));
            respond(exchange, 200, "{\"hits\":[\"Java 并发\"]}");
        });
        var config = config("search_tool", "GET", baseUrl + "/search?q={query}",
                Map.of("Authorization", "Bearer demo"), null);
        var args = MAPPER.createObjectNode().put("query", "Java & 线程池");

        var outcome = executor.execute(config, "u-1", "s-1", args);

        assertThat(outcome.ok()).isTrue();
        assertThat(outcome.modelResult()).contains("Java 并发");
        assertThat(seenAuth.get()).isEqualTo("Bearer demo");
        assertThat(seenUser.get()).isEqualTo("u-1");
    }

    @Test
    void post请求体模板对字符串做JSON转义() throws Exception {
        AtomicReference<String> seenBody = new AtomicReference<>();
        server.createContext("/submit", exchange -> {
            seenBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            respond(exchange, 200, "{\"ok\":true}");
        });
        var config = config("submit_tool", "POST", baseUrl + "/submit", Map.of(),
                "{\"note\":\"{note}\",\"count\":{count}}");
        var args = MAPPER.createObjectNode().put("note", "a\"b").put("count", 3);

        var outcome = executor.execute(config, "u-1", "s-1", args);

        assertThat(outcome.ok()).as(outcome.modelResult()).isTrue();
        assertThat(MAPPER.readTree(seenBody.get()).path("note").asText()).isEqualTo("a\"b");
        assertThat(MAPPER.readTree(seenBody.get()).path("count").asInt()).isEqualTo(3);
    }

    @Test
    void 非2xx与连接失败均转为失败文本不抛异常() throws Exception {
        server.createContext("/fail", exchange -> respond(exchange, 502, "bad gateway"));
        var fail = executor.execute(config("fail_tool", "GET", baseUrl + "/fail", Map.of(), null),
                "u-1", "s-1", MAPPER.createObjectNode());
        assertThat(fail.ok()).isFalse();
        assertThat(fail.modelResult()).contains("HTTP 502").contains("bad gateway");

        server.stop(0);
        var down = executor.execute(config("down_tool", "GET", baseUrl + "/fail", Map.of(), null),
                "u-1", "s-1", MAPPER.createObjectNode());
        assertThat(down.ok()).isFalse();
        assertThat(down.modelResult()).startsWith("工具执行失败：");
    }

    @Test
    void 响应超长时截断到模型上下文预算() {
        server.createContext("/big", exchange -> respond(exchange, 200, "x".repeat(5000)));
        var outcome = executor.execute(config("big_tool", "GET", baseUrl + "/big", Map.of(), null),
                "u-1", "s-1", MAPPER.createObjectNode());
        assertThat(outcome.ok()).isTrue();
        assertThat(outcome.modelResult()).hasSize(2000);
    }

    private static CustomToolConfig config(String name, String method, String url,
                                           Map<String, String> headers, String bodyTemplate) {
        return new CustomToolConfig(UUID.randomUUID().toString(), name, "ASSISTANT", method, url,
                headers, bodyTemplate, 3000, false);
    }

    private static void respond(com.sun.net.httpserver.HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, bytes.length);
        try (var out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
