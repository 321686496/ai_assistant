package com.aiinterview.v2.ai.career;

import com.aiinterview.v2.common.feign.client.AiCareerClient;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class JdAnalysisAgentTest {

    private CareerAgentSupport support;
    private JdAnalysisAgent agent;
    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        support = mock(CareerAgentSupport.class);
        agent = new JdAnalysisAgent(support);
    }

    @Test
    void 空JD原文直接拒绝不消耗模型调用() {
        assertThatThrownBy(() -> agent.analyze(
                new AiCareerClient.JdAnalysisCommand("u-1", "p-1", "  ", null)))
                .isInstanceOfSatisfying(CareerAgentException.class,
                        e -> assertThat(e.getCode()).isEqualTo("EMPTY_JD_TEXT"));
        verifyNoInteractions(support);
    }

    @Test
    void 无简历档案时提示词标注占位并透传产出() {
        // compact 是无状态纯函数，让 mock 走真实实现以断言提示词里的占位内容
        when(support.compact(any())).thenCallRealMethod();
        JsonNode payload = mapper.createObjectNode().put("positionTitle", "Java 后端");
        ArgumentCaptor<String> block = ArgumentCaptor.forClass(String.class);
        when(support.run(eq(JdAnalysisAgent.SKILL), block.capture(), eq(JdAnalysisAgent.MAX_TOKENS)))
                .thenReturn(payload);

        JsonNode result = agent.analyze(new AiCareerClient.JdAnalysisCommand("u-1", "p-1",
                "负责订单系统研发，要求熟悉 Java 与 Kafka", null));

        assertThat(result).isSameAs(payload);
        assertThat(block.getValue()).contains("订单系统").contains(CareerAgentSupport.NO_INPUT);
    }

    @Test
    void 有简历档案时档案JSON进入提示词() {
        when(support.compact(any())).thenCallRealMethod();
        when(support.run(anyString(), anyString(), anyInt())).thenReturn(mapper.createObjectNode());
        ObjectNode profile = mapper.createObjectNode();
        profile.putArray("riskPoints").add("近半年空窗期");

        agent.analyze(new AiCareerClient.JdAnalysisCommand("u-1", "p-1", "负责订单系统研发", profile));

        ArgumentCaptor<String> block = ArgumentCaptor.forClass(String.class);
        verify(support).run(eq(JdAnalysisAgent.SKILL), block.capture(), eq(JdAnalysisAgent.MAX_TOKENS));
        assertThat(block.getValue()).contains("空窗期");
    }
}
