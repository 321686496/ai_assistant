package com.aiinterview.v2.ai.question;

import com.aiinterview.v2.ai.service.AiGateway;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AiQuestionGenAgentTest {

    private AiGateway gateway;
    private AiQuestionGenAgent agent;

    @BeforeEach
    void setUp() {
        gateway = mock(AiGateway.class);
        agent = new AiQuestionGenAgent(gateway);
    }

    @Test
    void 成功生成并归一化题组() {
        when(gateway.chat(anyString(), anyString(), eq(true), anyInt(), eq(0.4), isNull()))
                .thenReturn("""
                        ```json
                        {"questions":[
                          {"title":"讲讲 HashMap","content":"描述底层结构","type":"concept","difficulty":"HARD","tags":["Java"],"referenceAnswer":"要点"},
                          {"content":"无标题题","type":"WRONG_TYPE","difficulty":"WRONG"},
                          {"title":"缺内容题"},
                          {"title":"截断题","content":"x","type":"CODING"}
                        ]}
                        ```""");

        JsonNode result = agent.generate("u-1", "rid", null, null, 3, List.of("CODING"));

        assertThat(result.path("generated").asBoolean()).isTrue();
        JsonNode questions = result.path("questions");
        assertThat(questions.size()).isEqualTo(3); // 缺内容题被丢弃
        assertThat(questions.get(0).path("type").asText()).isEqualTo("CONCEPT");  // 小写宽容归一
        assertThat(questions.get(1).path("type").asText()).isEqualTo("CONCEPT");  // 非法值归一
        assertThat(questions.get(1).path("difficulty").asText()).isEqualTo("MEDIUM");
        assertThat(questions.get(1).path("title").asText()).isEqualTo("无标题题"); // title 缺失取 content
        assertThat(questions.get(1).path("tags").isArray()).isTrue();             // tags 缺失归一为 []
    }

    @Test
    void 数量截断到上限且count缺省为5() {
        StringBuilder many = new StringBuilder("{\"questions\":[");
        for (int i = 0; i < 8; i++) {
            many.append("{\"content\":\"题").append(i).append("\"},");
        }
        many.setLength(many.length() - 1);
        many.append("]}");
        when(gateway.chat(anyString(), anyString(), eq(true), anyInt(), eq(0.4), isNull()))
                .thenReturn(many.toString());

        JsonNode result = agent.generate("u-1", "rid", null, null, 3, null);
        assertThat(result.path("questions").size()).isEqualTo(3);  // count=3 截断

        JsonNode defaulted = agent.generate("u-1", "rid", null, null, null, null);
        assertThat(defaulted.path("questions").size()).isEqualTo(5); // 缺省 5
    }

    @Test
    void 题组为空时返回失败节点() {
        when(gateway.chat(anyString(), anyString(), eq(true), anyInt(), eq(0.4), isNull()))
                .thenReturn("{\"questions\":[]}");

        JsonNode result = agent.generate("u-1", "rid", null, null, 5, null);

        assertThat(result.path("generated").asBoolean()).isFalse();
        assertThat(result.path("code").asText()).isEqualTo("AI_EMPTY_RESULT");
    }

    @Test
    void 模型密钥缺失降级不抛异常() {
        when(gateway.chat(anyString(), anyString(), eq(true), anyInt(), eq(0.4), isNull()))
                .thenThrow(new AiGateway.AiUnavailableException("未配置模型密钥"));

        JsonNode result = agent.generate("u-1", "rid", null, null, 5, null);

        assertThat(result.path("generated").asBoolean()).isFalse();
        assertThat(result.path("code").asText()).isEqualTo("AI_UNAVAILABLE");
    }

    @Test
    void 输出非JSON时返回解析失败() {
        when(gateway.chat(anyString(), anyString(), eq(true), anyInt(), eq(0.4), isNull()))
                .thenReturn("抱歉我无法生成题目");

        JsonNode result = agent.generate("u-1", "rid", null, null, 5, null);

        assertThat(result.path("generated").asBoolean()).isFalse();
        assertThat(result.path("code").asText()).isEqualTo("AI_PARSE_FAILED");
    }
}
