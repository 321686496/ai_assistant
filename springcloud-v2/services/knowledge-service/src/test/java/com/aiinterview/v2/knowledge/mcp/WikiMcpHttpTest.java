package com.aiinterview.v2.knowledge.mcp;

import com.aiinterview.v2.common.web.InternalAuthFilter;
import com.aiinterview.v2.knowledge.dto.SearchView;
import com.aiinterview.v2.knowledge.service.WikiService;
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
import org.springframework.context.annotation.ComponentScan;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@SpringBootTest(classes = WikiMcpHttpTest.TestApp.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class WikiMcpHttpTest {
    private static final String TOKEN = "mcp-test-token";
    private static final String TOOL = "search_public_interview_wiki";

    @LocalServerPort int port;
    @Autowired ObjectMapper mapper;
    @Autowired WikiService wiki;
    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void discoversAndCallsThePublicWikiToolOverHttp() throws Exception {
        when(wiki.search("Spring事务", 5)).thenReturn(new SearchView("Spring事务", "keyword", List.of(
                new SearchView.Hit("wiki-1", "事务传播", "Spring", "公开条目正文", 1, "wiki"))));

        String initialize = """
                {"jsonrpc":"2.0","id":1,"method":"initialize","params":{
                  "protocolVersion":"2025-06-18","capabilities":{},"clientInfo":{"name":"test","version":"1"}}}
                """;
        assertThat(post(initialize, null).statusCode()).isEqualTo(401);
        verifyNoInteractions(wiki);
        JsonNode initialized = result(initialize);
        assertThat(initialized.path("protocolVersion").asText()).isEqualTo("2025-06-18");
        assertThat(initialized.path("capabilities").has("tools")).isTrue();
        assertThat(post("""
                {"jsonrpc":"2.0","method":"notifications/initialized"}
                """, TOKEN).statusCode()).isEqualTo(202);

        JsonNode tools = result("""
                {"jsonrpc":"2.0","id":2,"method":"tools/list"}
                """).path("tools");
        assertThat(tools.size()).isEqualTo(1);
        assertThat(tools.get(0).path("name").asText()).isEqualTo(TOOL);
        assertThat(tools.get(0).at("/inputSchema/properties/query/type").asText()).isEqualTo("string");

        JsonNode response = result("""
                {"jsonrpc":"2.0","id":3,"method":"tools/call","params":{
                  "name":"search_public_interview_wiki","arguments":{"query":"Spring事务"}}}
                """);
        JsonNode source = response.at("/structuredContent/sources/0");
        assertThat(source.path("sourceId").asText()).isEqualTo("wiki-1");
        assertThat(source.path("title").asText()).isEqualTo("事务传播");
        assertThat(source.path("content").asText()).isEqualTo("公开条目正文");
        assertThat(mapper.readTree(response.at("/content/0/text").asText()))
                .isEqualTo(response.path("structuredContent"));
        verify(wiki).search("Spring事务", 5);

        HttpResponse<String> invalid = post("""
                {"jsonrpc":"2.0","id":4,"method":"tools/call","params":{
                  "name":"search_public_interview_wiki","arguments":{"query":"Spring事务","userId":"private"}}}
                """, TOKEN);
        assertThat(mapper.readTree(invalid.body()).at("/error/code").asInt()).isEqualTo(-32602);
    }

    private JsonNode result(String request) throws Exception {
        HttpResponse<String> response = post(request, TOKEN);
        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode envelope = mapper.readTree(response.body());
        assertThat(envelope.path("jsonrpc").asText()).isEqualTo("2.0");
        assertThat(envelope.path("id")).isEqualTo(mapper.readTree(request).path("id"));
        return envelope.path("result");
    }

    private HttpResponse<String> post(String body, String token) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/internal/mcp"))
                .timeout(Duration.ofSeconds(5))
                .header("Accept", "application/json, text/event-stream")
                .header("Content-Type", "application/json")
                .header("MCP-Protocol-Version", "2025-06-18")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (token != null) {
            request.header("X-Internal-Token", token);
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    @SpringBootConfiguration
    @ImportAutoConfiguration({ServletWebServerFactoryAutoConfiguration.class, DispatcherServletAutoConfiguration.class,
            WebMvcAutoConfiguration.class, JacksonAutoConfiguration.class, HttpMessageConvertersAutoConfiguration.class})
    @ComponentScan(basePackageClasses = WikiMcpHttpTest.class)
    static class TestApp {
        @Bean WikiService wikiService() { return mock(WikiService.class); }
        @Bean InternalAuthFilter internalAuthFilter() { return new InternalAuthFilter(TOKEN); }
    }
}
