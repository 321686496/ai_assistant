package com.aiinterview.v2.knowledge.web;

import com.aiinterview.v2.common.web.GlobalExceptionHandler;
import com.aiinterview.v2.common.web.InternalAuthFilter;
import com.aiinterview.v2.knowledge.messaging.KnowledgeIndexPublisher;
import com.aiinterview.v2.knowledge.repository.KnowledgeChunkRepository;
import com.aiinterview.v2.knowledge.repository.KnowledgeDocumentRepository;
import com.aiinterview.v2.knowledge.service.DualSearchService;
import com.aiinterview.v2.knowledge.service.DocumentParser;
import com.aiinterview.v2.knowledge.service.EmbeddingService;
import com.aiinterview.v2.knowledge.service.KnowledgeService;
import com.aiinterview.v2.knowledge.service.TextChunker;
import com.aiinterview.v2.knowledge.service.VectorStore;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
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

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

@SpringBootTest(classes = InternalExtractHttpTest.TestApp.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class InternalExtractHttpTest {

    private static final String TOKEN = "extract-test-token";

    @LocalServerPort int port;
    private final HttpClient http = HttpClient.newHttpClient();

    @Autowired DocumentParser parser;

    @Test
    void 抽取txt文件文本() throws Exception {
        String body = command("简历.txt", "姓名：张三\n技能：Java");
        HttpResponse<String> response = post(body, TOKEN);
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("\"success\":true");
        assertThat(response.body()).contains("\"fileType\":\"txt\"");
        assertThat(response.body()).contains("技能：Java");
    }

    @Test
    void 缺少base64内容返回400() throws Exception {
        HttpResponse<String> response = post("{\"filename\":\"resume.pdf\",\"contentBase64\":\"\"}", TOKEN);
        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.body()).contains("EMPTY_CONTENT");
    }

    @Test
    void 不支持的类型返回400() throws Exception {
        HttpResponse<String> response = post(command("photo.jpg", "aGk="), TOKEN);
        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.body()).contains("UNSUPPORTED_TYPE");
    }

    @Test
    void 缺少内部令牌返回401() throws Exception {
        HttpResponse<String> response = post(command("简历.txt", "hello"), null);
        assertThat(response.statusCode()).isEqualTo(401);
    }

    private String command(String filename, String content) {
        return "{\"filename\":\"" + filename + "\",\"contentBase64\":\""
                + Base64.getEncoder().encodeToString(content.getBytes(StandardCharsets.UTF_8)) + "\"}";
    }

    private HttpResponse<String> post(String body, String token) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/internal/knowledge/extract"))
                .timeout(Duration.ofSeconds(5))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (token != null) {
            builder.header("X-Internal-Token", token);
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    /**
     * 最小切片：只装配内部抽取链路所需的 bean（真实 DocumentParser / KnowledgeService / 控制器），
     * 存储、向量与检索依赖用 mock 隔离；InternalAuthFilter 与 GlobalExceptionHandler 保持与主应用一致。
     */
    @SpringBootConfiguration
    @ImportAutoConfiguration({ServletWebServerFactoryAutoConfiguration.class, DispatcherServletAutoConfiguration.class,
            WebMvcAutoConfiguration.class, JacksonAutoConfiguration.class, HttpMessageConvertersAutoConfiguration.class})
    static class TestApp {
        @Bean InternalAuthFilter internalAuthFilter() {
            return new InternalAuthFilter(TOKEN);
        }

        @Bean GlobalExceptionHandler globalExceptionHandler() {
            return new GlobalExceptionHandler();
        }

        @Bean DocumentParser documentParser() {
            return new DocumentParser();
        }

        @Bean InternalKnowledgeController internalKnowledgeController(KnowledgeService knowledgeService) {
            return new InternalKnowledgeController(knowledgeService, mock(DualSearchService.class));
        }

        @Bean KnowledgeService knowledgeService(DocumentParser parser,
                                                ObjectProvider<KnowledgeIndexPublisher> publisherProvider) {
            return new KnowledgeService(mock(KnowledgeDocumentRepository.class), mock(KnowledgeChunkRepository.class),
                    parser, new TextChunker(), mock(EmbeddingService.class), mock(VectorStore.class),
                    publisherProvider, false, 500, 80, 4, 0.12, 400, "auto");
        }
    }
}
