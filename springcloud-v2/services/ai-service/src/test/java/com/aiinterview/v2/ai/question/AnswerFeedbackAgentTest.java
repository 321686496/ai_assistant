package com.aiinterview.v2.ai.question;

import com.aiinterview.v2.ai.service.AiGateway;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AnswerFeedbackAgentTest {

    private AiGateway gateway;
    private AnswerFeedbackAgent agent;

    @BeforeEach
    void setUp() {
        gateway = mock(AiGateway.class);
        agent = new AnswerFeedbackAgent(gateway);
    }

    @Test
    void 批改成功并归一化字段() {
        when(gateway.chat(anyString(), anyString(), eq(true), anyInt(), eq(0.3), isNull()))
                .thenReturn("""
                        ```json
                        {"feedback":{"score":85,"verdict":"good","strengths":["结论先行"],"gaps":[],
                         "referenceComparison":"覆盖 3/4 要点","suggestions":["补充量化结果"],
                         "keyPoints":["要点1"]}}
                        ```""");

        JsonNode result = agent.feedback("u-1", "r-1", new ObjectMapper().createObjectNode()
                        .put("title", "题目"), "CODING", "我的作答", "参考答案");

        assertThat(result.path("generated").asBoolean()).isTrue();
        JsonNode feedback = result.path("feedback");
        assertThat(feedback.path("score").asInt()).isEqualTo(85);
        assertThat(feedback.path("verdict").asText()).isEqualTo("GOOD");       // 小写归一为大写
        assertThat(feedback.path("gaps").isArray()).isTrue();                  // 空数组保留
        assertThat(feedback.path("referenceComparison").asText()).isNotBlank();
    }

    @Test
    void 分数越界裁剪且verdict非法归一() {
        when(gateway.chat(anyString(), anyString(), eq(true), anyInt(), eq(0.3), isNull()))
                .thenReturn("{\"feedback\":{\"score\":150,\"verdict\":\"UNKNOWN\"}}");

        JsonNode result = agent.feedback("u-1", "r-1", null, "CODING", "我的作答", null);

        assertThat(result.path("feedback").path("score").asInt()).isEqualTo(100);
        assertThat(result.path("feedback").path("verdict").asText()).isEqualTo("PARTIAL");
        assertThat(result.path("feedback").path("strengths").size()).isZero();
    }

    @Test
    void 空作答直接失败不调模型() {
        JsonNode result = agent.feedback("u-1", "r-1", null, "CODING", "  ", null);

        assertThat(result.path("generated").asBoolean()).isFalse();
        assertThat(result.path("code").asText()).isEqualTo("EMPTY_INPUT");
        org.mockito.Mockito.verifyNoInteractions(gateway);
    }

    @Test
    void 模型不可用降级不抛异常() {
        when(gateway.chat(anyString(), anyString(), eq(true), anyInt(), eq(0.3), isNull()))
                .thenThrow(new AiGateway.AiUnavailableException("未配置模型密钥"));

        JsonNode result = agent.feedback("u-1", "r-1", null, "CODING", "我的作答", null);

        assertThat(result.path("generated").asBoolean()).isFalse();
        assertThat(result.path("code").asText()).isEqualTo("AI_UNAVAILABLE");
    }
}
