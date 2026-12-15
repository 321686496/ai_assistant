package com.aiinterview.v2.interview.web;

import com.aiinterview.v2.common.web.InternalAuthFilter;
import com.aiinterview.v2.interview.dto.InterviewView;
import com.aiinterview.v2.interview.repository.InterviewRepository;
import com.aiinterview.v2.interview.service.InterviewService;
import com.aiinterview.v2.interview.service.ScenarioService;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@SpringBootTest(classes = InternalInterviewLinkHttpTest.TestApp.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class InternalInterviewLinkHttpTest {

    private static final String TOKEN = "link-test-token";

    @LocalServerPort int port;
    @Autowired ObjectMapper mapper;
    @MockitoBean InterviewService interviewService;
    @MockitoBean ScenarioService scenarioService;
    @MockitoBean InterviewRepository interviewRepository;
    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void 按申请查询面试列表() throws Exception {
        InterviewView view = new InterviewView("i-1", "面试", "FINISHED", "s-1", null,
                null, 60, 0, 1, null, 0, false, "app-1", "round-1");
        when(interviewService.listByApplication("app-1")).thenReturn(List.of(view));

        HttpResponse<String> response = get("/internal/interviews/by-application/app-1");
        assertThat(response.statusCode()).isEqualTo(200);
        var json = mapper.readTree(response.body());
        assertThat(json.at("/data/0/applicationId").asText()).isEqualTo("app-1");
        assertThat(json.at("/data/0/roundId").asText()).isEqualTo("round-1");
    }

    @Test
    void 解除申请关联返回解除条数() throws Exception {
        when(interviewService.detachApplication("app-1")).thenReturn(3);

        HttpResponse<String> response = post("/internal/interviews/detach-application",
                "{\"applicationId\":\"app-1\"}");
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(mapper.readTree(response.body()).at("/data/detached").asInt()).isEqualTo(3);
    }

    private HttpResponse<String> get(String path) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(5))
                .header("X-Internal-Token", TOKEN)
                .GET().build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> post(String path, String body) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(5))
                .header("X-Internal-Token", TOKEN)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    @SpringBootConfiguration
    @ImportAutoConfiguration({ServletWebServerFactoryAutoConfiguration.class, DispatcherServletAutoConfiguration.class,
            WebMvcAutoConfiguration.class, JacksonAutoConfiguration.class, HttpMessageConvertersAutoConfiguration.class})
    @ComponentScan(basePackageClasses = InternalInterviewController.class)
    static class TestApp {
        @Bean InternalAuthFilter internalAuthFilter() {
            return new InternalAuthFilter(TOKEN);
        }
    }
}
