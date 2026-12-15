package com.aiinterview.v2.ai.career;

import com.aiinterview.v2.common.feign.client.AiCareerClient;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ResumeParseAgentTest {

    private CareerAgentSupport support;
    private ResumeParseAgent agent;

    @BeforeEach
    void setUp() {
        support = mock(CareerAgentSupport.class);
        agent = new ResumeParseAgent(support);
    }

    @Test
    void 空简历原文直接拒绝不消耗模型调用() {
        assertThatThrownBy(() -> agent.parse(new AiCareerClient.ResumeParseCommand("u-1", "r-1", "   ")))
                .isInstanceOfSatisfying(CareerAgentException.class,
                        e -> assertThat(e.getCode()).isEqualTo("EMPTY_RESUME_TEXT"));
        verifyNoInteractions(support);
    }

    @Test
    void 组装提示词并透传模型产出() {
        JsonNode payload = new ObjectMapper().createObjectNode().put("summary", "5 年 Java 后端");
        ArgumentCaptor<String> block = ArgumentCaptor.forClass(String.class);
        when(support.run(eq(ResumeParseAgent.SKILL), block.capture(), eq(ResumeParseAgent.MAX_TOKENS)))
                .thenReturn(payload);

        JsonNode result = agent.parse(new AiCareerClient.ResumeParseCommand("u-1", "r-1",
                "张三，5 年 Java 经验，负责订单系统"));

        assertThat(result).isSameAs(payload);
        assertThat(block.getValue()).contains("张三").contains("简历原文");
    }

    @Test
    void 超长简历原文被截断保护上下文() {
        when(support.run(anyString(), anyString(), anyInt()))
                .thenReturn(new ObjectMapper().createObjectNode());
        agent.parse(new AiCareerClient.ResumeParseCommand("u-1", "r-1", "字".repeat(40000)));

        ArgumentCaptor<String> block = ArgumentCaptor.forClass(String.class);
        verify(support).run(eq(ResumeParseAgent.SKILL), block.capture(), eq(ResumeParseAgent.MAX_TOKENS));
        assertThat(block.getValue().length()).isLessThan(40000);
    }
}
