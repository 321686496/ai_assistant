package com.aiinterview.v2.ai.question;

import com.aiinterview.v2.ai.service.AiGateway;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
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
        stubChat("""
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
        stubUniqueBatches();

        JsonNode result = agent.generate("u-1", "rid", null, null, 3, null);
        assertThat(result.path("questions").size()).isEqualTo(3);  // count=3 截断

        JsonNode defaulted = agent.generate("u-1", "rid", null, null, null, null);
        assertThat(defaulted.path("questions").size()).isEqualTo(5); // 缺省 5
    }

    @Test
    void 题组为空时返回失败节点() {
        stubChat("{\"questions\":[]}");

        JsonNode result = agent.generate("u-1", "rid", null, null, 5, null);

        assertThat(result.path("generated").asBoolean()).isFalse();
        assertThat(result.path("code").asText()).isEqualTo("AI_EMPTY_RESULT");
    }

    @Test
    void 模型密钥缺失降级不抛异常() {
        when(gateway.chat(anyString(), anyString(), anyBoolean(), anyInt(), anyDouble(), isNull()))
                .thenThrow(new AiGateway.AiUnavailableException("未配置模型密钥"));

        JsonNode result = agent.generate("u-1", "rid", null, null, 5, null);

        assertThat(result.path("generated").asBoolean()).isFalse();
        assertThat(result.path("code").asText()).isEqualTo("AI_UNAVAILABLE");
    }

    @Test
    void 输出非JSON时返回解析失败() {
        stubChat("抱歉我无法生成题目");

        JsonNode result = agent.generate("u-1", "rid", null, null, 5, null);

        assertThat(result.path("generated").asBoolean()).isFalse();
        assertThat(result.path("code").asText()).isEqualTo("AI_PARSE_FAILED");
    }

    @Test
    void 十道题分批并行生成且主题传入提示词() {
        when(gateway.chat(anyString(), contains("出题主题（所有题目必须紧扣该主题）：Python"),
                eq(true), anyInt(), anyDouble(), isNull()))
                .thenAnswer(invocation -> {
                    String user = invocation.getArgument(1);
                    int start = user.contains("第 5~7 题") ? 10 : user.contains("第 8~10 题") ? 20 : 0;
                    int size = user.contains("第 1~4 题") ? 4 : 3;
                    StringBuilder json = new StringBuilder("{\"questions\":[");
                    for (int i = start; i < start + size; i++) {
                        if (i > start) json.append(',');
                        json.append("{\"title\":\"Python 题").append(i)
                                .append("\",\"content\":\"Python 内容 ").append(i)
                                .append("\",\"type\":\"CONCEPT\",\"referenceAnswer\":\"要点\"}");
                    }
                    return json.append("]}").toString();
                });

        JsonNode result = agent.generate("u-1", "rid", null, null, 10, null, "Python");

        assertThat(result.path("generated").asBoolean()).isTrue();
        assertThat(result.path("questions").size()).isEqualTo(10);
        assertThat(result.path("questions").get(0).path("title").asText()).isEqualTo("Python 题0");
    }

    @Test
    void 截断JSON可打捞完整题目且部分批次失败仍能产出() {
        when(gateway.chat(anyString(), anyString(), eq(true), anyInt(), eq(0.4), isNull()))
                .thenAnswer(invocation -> {
                    String user = invocation.getArgument(1);
                    if (user.contains("第 1~4 题")) {
                        return "{\"questions\":[{\"title\":\"完整题\",\"content\":\"有内容\",\"type\":\"CONCEPT\"},"
                                + "{\"title\":\"残尾题\",\"content\":\"被截断";
                    }
                    throw new AiGateway.AiUnavailableException("模型调用失败：request timed out");
                });
        when(gateway.chat(anyString(), anyString(), eq(true), anyInt(), eq(0.2), isNull()))
                .thenThrow(new AiGateway.AiUnavailableException("模型调用失败：request timed out"));

        JsonNode result = agent.generate("u-1", "rid", null, null, 10, null, null);

        assertThat(result.path("generated").asBoolean()).isTrue();
        assertThat(result.path("questions").size()).isEqualTo(1);
        assertThat(result.path("questions").get(0).path("title").asText()).isEqualTo("完整题");
    }

    @Test
    void 批次拆分均衡() {
        assertThat(AiQuestionGenAgent.splitBatches(10)).hasSize(3);
        assertThat(AiQuestionGenAgent.splitBatches(5)).hasSize(2);
        assertThat(AiQuestionGenAgent.splitBatches(3)).hasSize(1);
    }

    private void stubChat(String response) {
        when(gateway.chat(anyString(), anyString(), anyBoolean(), anyInt(), anyDouble(), isNull()))
                .thenReturn(response);
    }

    /** 按提示词中的批次区间返回互不重复的题目，模拟真实模型按批次出不同题。 */
    private void stubUniqueBatches() {
        when(gateway.chat(anyString(), anyString(), anyBoolean(), anyInt(), anyDouble(), isNull()))
                .thenAnswer(invocation -> {
                    String user = invocation.getArgument(1);
                    var matcher = java.util.regex.Pattern.compile("本批为第 (\\d+)~(\\d+) 题").matcher(user);
                    int start = 0;
                    int size = 3;
                    if (matcher.find()) {
                        start = Integer.parseInt(matcher.group(1)) - 1;
                        size = Integer.parseInt(matcher.group(2)) - start;
                    }
                    StringBuilder json = new StringBuilder("{\"questions\":[");
                    for (int i = start; i < start + size; i++) {
                        if (i > start) json.append(',');
                        json.append("{\"content\":\"题").append(i).append("\"}");
                    }
                    return json.append("]}").toString();
                });
    }
}
