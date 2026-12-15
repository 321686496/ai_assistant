package com.aiinterview.v2.ai.career;

import com.aiinterview.v2.ai.service.AiConfigGroupService;
import com.aiinterview.v2.ai.service.AiConfigGroupService.ModelConfig;
import com.aiinterview.v2.ai.service.AiConfigGroupService.ModelRole;
import com.aiinterview.v2.ai.service.AiGateway;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class CareerAgentSupportTest {

    private AiConfigGroupService configService;
    private AiGateway gateway;
    private CareerAgentSupport support;
    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        configService = mock(AiConfigGroupService.class);
        gateway = mock(AiGateway.class);
        support = new CareerAgentSupport(configService, gateway, mapper);
    }

    private void givenKey(String apiKey) {
        when(configService.modelConfig(ModelRole.chat))
                .thenReturn(new ModelConfig("https://example.com/v1", apiKey, "gpt-test"));
    }

    @Test
    void 未配置密钥时抛AI_NOT_CONFIGURED且不调用模型() {
        givenKey("");
        assertThatThrownBy(() -> support.run("resume-parse", "输入块", 1000))
                .isInstanceOfSatisfying(CareerAgentException.class, e -> {
                    assertThat(e.getCode()).isEqualTo("AI_NOT_CONFIGURED");
                    assertThat(e.getStatus()).isEqualTo(422);
                });
        verifyNoInteractions(gateway);
    }

    @Test
    void 成功时提取围栏内JSON并以jsonMode调用chat角色() {
        givenKey("configured-key");
        when(gateway.chat(anyString(), anyString(), eq(true), anyInt(), anyDouble(), isNull()))
                .thenReturn("好的，结果如下：\n```json\n{\"summary\":\"5 年 Java\"}\n```");

        JsonNode node = support.run("resume-parse", "输入块", 2000);

        assertThat(node.path("summary").asText()).isEqualTo("5 年 Java");
        org.mockito.ArgumentCaptor<String> system = org.mockito.ArgumentCaptor.forClass(String.class);
        org.mockito.Mockito.verify(gateway).chat(system.capture(), eq("输入块"),
                eq(true), eq(2000), eq(CareerAgentSupport.TEMPERATURE), isNull());
        assertThat(system.getValue()).contains("简历解析 Agent");
    }

    @Test
    void 模型调用失败时抛AI_UNAVAILABLE() {
        givenKey("configured-key");
        when(gateway.chat(anyString(), anyString(), eq(true), anyInt(), anyDouble(), isNull()))
                .thenThrow(new AiGateway.AiUnavailableException("模型调用失败：超时"));
        assertThatThrownBy(() -> support.run("jd-analysis", "输入块", 1000))
                .isInstanceOfSatisfying(CareerAgentException.class,
                        e -> assertThat(e.getCode()).isEqualTo("AI_UNAVAILABLE"));
    }

    @Test
    void 无JSON输出时抛AI_PARSE_FAILED() {
        givenKey("configured-key");
        when(gateway.chat(anyString(), anyString(), eq(true), anyInt(), anyDouble(), isNull()))
                .thenReturn("抱歉，我无法解析这份简历。");
        assertThatThrownBy(() -> support.run("resume-parse", "输入块", 1000))
                .isInstanceOfSatisfying(CareerAgentException.class,
                        e -> assertThat(e.getCode()).isEqualTo("AI_PARSE_FAILED"));
    }

    @Test
    void 非法JSON结构时抛AI_PARSE_FAILED() {
        givenKey("configured-key");
        // JsonExtract 能截出 {"education": }，但 readTree 失败 → 同样按解析失败降级
        when(gateway.chat(anyString(), anyString(), eq(true), anyInt(), anyDouble(), isNull()))
                .thenReturn("{\"education\": }");
        assertThatThrownBy(() -> support.run("resume-parse", "输入块", 1000))
                .isInstanceOfSatisfying(CareerAgentException.class,
                        e -> assertThat(e.getCode()).isEqualTo("AI_PARSE_FAILED"));
    }

    @Test
    void 提示词模板缺失时抛AI_PROMPT_MISSING() {
        givenKey("configured-key");
        assertThatThrownBy(() -> support.run("no-such-skill", "输入块", 1000))
                .isInstanceOfSatisfying(CareerAgentException.class,
                        e -> assertThat(e.getCode()).isEqualTo("AI_PROMPT_MISSING"));
    }

    @Test
    void compact把空输入转为占位说明() {
        assertThat(support.compact(null)).isEqualTo(CareerAgentSupport.NO_INPUT);
        assertThat(support.compact(mapper.nullNode())).isEqualTo(CareerAgentSupport.NO_INPUT);
        assertThat(support.compact(mapper.createObjectNode().put("name", "字节"))).contains("字节");
        assertThat(support.compactList(null)).isEqualTo(CareerAgentSupport.NO_INPUT);
        assertThat(support.compactList(java.util.List.of())).isEqualTo(CareerAgentSupport.NO_INPUT);
        assertThat(support.compactList(java.util.List.of(mapper.createObjectNode().put("id", "of-1"))))
                .contains("of-1");
        assertThat(CareerAgentSupport.truncate("abcdef", 3)).isEqualTo("abc");
        assertThat(CareerAgentSupport.truncate(null, 3)).isEmpty();
    }
}
