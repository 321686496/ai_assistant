package com.aiinterview.v2.ai.assistant;

import com.aiinterview.v2.ai.assistant.AgentToolRegistry.CustomToolCommand;
import com.aiinterview.v2.ai.assistant.entity.AgentToolSetting;
import com.aiinterview.v2.ai.assistant.entity.CustomAgentTool;
import com.aiinterview.v2.ai.assistant.repository.AgentToolSettingRepository;
import com.aiinterview.v2.ai.assistant.repository.CustomAgentToolRepository;
import com.aiinterview.v2.ai.career.RoundBriefingAgent;
import com.aiinterview.v2.common.feign.client.CareerInternalClient;
import com.aiinterview.v2.common.feign.client.InterviewInternalClient;
import com.aiinterview.v2.common.feign.client.QuestionInternalClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** AssistantTools 与工具配置中心联动：停用的工具不可执行、自定义工具动态生效、高危确认复用。 */
class AssistantToolsDynamicTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private final Map<String, AgentToolSetting> settings = new ConcurrentHashMap<>();
    private final Map<String, CustomAgentTool> customs = new ConcurrentHashMap<>();
    private final AgentToolSettingRepository settingRepo = mock(AgentToolSettingRepository.class);
    private final CustomAgentToolRepository customRepo = mock(CustomAgentToolRepository.class);
    private final AgentToolRegistry registry = new AgentToolRegistry(settingRepo, customRepo, "test-secret");
    private final CustomToolExecutor executor = new CustomToolExecutor(MAPPER);
    private final InterviewInternalClient interviews = mock(InterviewInternalClient.class);
    private final AssistantActionService actions = AssistantToolsTestSupport.actions().service();
    private final AssistantTools tools = new AssistantTools(
            mock(CareerInternalClient.class), mock(QuestionInternalClient.class), interviews,
            actions, mock(RoundBriefingAgent.class), MAPPER, org.springframework.web.client.RestClient.builder(),
            "http://localhost:8085", "test-token", registry, executor);
    private HttpServer server;
    private String baseUrl;

    @BeforeEach
    void setUp() throws IOException {
        when(settingRepo.findAll()).thenAnswer(inv -> settings.values().stream().toList());
        when(settingRepo.findById(any())).thenAnswer(inv -> Optional.ofNullable(settings.get(inv.getArgument(0))));
        doAnswer(inv -> {
            AgentToolSetting entity = inv.getArgument(0);
            settings.put(entity.getName(), entity);
            return entity;
        }).when(settingRepo).save(any());
        when(customRepo.findAllByOrderByNameAsc()).thenAnswer(inv -> customs.values().stream().toList());
        when(customRepo.findById(any())).thenAnswer(inv -> Optional.ofNullable(customs.get(inv.getArgument(0))));
        doAnswer(inv -> {
            CustomAgentTool entity = inv.getArgument(0);
            customs.put(entity.getId(), entity);
            return entity;
        }).when(customRepo).save(any());

        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/echo", exchange -> {
            byte[] bytes = "{\"pong\":true}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            try (var out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void tearDown() {
        if (server != null) server.stop(0);
    }

    @Test
    void 停用内置工具后模型清单与执行同时失效() {
        assertThat(tools.specifications()).extracting("name").contains("get_position");
        registry.setBuiltinEnabled("get_position", false);
        assertThat(tools.specifications()).extracting("name").doesNotContain("get_position");
        var outcome = tools.execute("u-1", "s-1", "get_position",
                MAPPER.createObjectNode().put("positionId", "p-1"));
        assertThat(outcome.ok()).isFalse();
        assertThat(outcome.modelResult()).contains("已在后台停用");
    }

    @Test
    void 自定义工具创建后立即出现在清单并执行() {
        registry.createCustom(command("ping_custom", false));
        assertThat(tools.specifications()).extracting("name").contains("ping_custom");
        var outcome = tools.execute("u-1", "s-1", "ping_custom", MAPPER.createObjectNode());
        assertThat(outcome.ok()).isTrue();
        assertThat(outcome.modelResult()).contains("pong");

        registry.setCustomEnabled(registry.listTools().stream()
                .filter(view -> view.name().equals("ping_custom")).findFirst().orElseThrow().id(), false);
        assertThat(tools.specifications()).extracting("name").doesNotContain("ping_custom");
    }

    @Test
    void 高危自定义工具首轮只生成确认卡片() {
        registry.createCustom(command("risky_custom", true));
        var outcome = tools.execute("u-1", "s-1", "risky_custom", MAPPER.createObjectNode());
        assertThat(outcome.ok()).isTrue();
        assertThat(outcome.pendingActionId()).isNotBlank();
        assertThat(outcome.modelResult()).contains("等待用户确认");
        verifyNoInteractions(interviews);
    }

    private CustomToolCommand command(String name, boolean highRisk) {
        return new CustomToolCommand(name, "ASSISTANT", "测试工具",
                "{\"type\":\"object\",\"properties\":{}}", "GET", baseUrl + "/echo",
                null, null, 3000, true, highRisk, "");
    }
}
