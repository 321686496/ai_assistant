package com.aiinterview.v2.ai.career;

import com.aiinterview.v2.common.feign.client.AiCareerClient;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RoundBriefingAgentTest {

    private CareerAgentSupport support;
    private RoundBriefingAgent agent;
    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        support = mock(CareerAgentSupport.class);
        agent = new RoundBriefingAgent(support);
    }

    @Test
    void 全空输入时四个数据块均标注占位说明() {
        // compact / compactList 是无状态纯函数，让 mock 走真实实现以断言提示词里的占位内容
        when(support.compact(any())).thenCallRealMethod();
        when(support.compactList(any())).thenCallRealMethod();
        when(support.run(anyString(), anyString(), anyInt())).thenReturn(mapper.createObjectNode());

        agent.roundBriefing(new AiCareerClient.BriefingCommand("u-1", "rd-1", null, null, null, null));

        ArgumentCaptor<String> block = ArgumentCaptor.forClass(String.class);
        verify(support).run(eq(RoundBriefingAgent.SKILL), block.capture(), eq(RoundBriefingAgent.MAX_TOKENS));
        // JD 分析 / 简历档案 / 复盘摘要 / 公司信息 共 4 处「（无）」
        assertThat(block.getValue().split(CareerAgentSupport.NO_INPUT, -1).length - 1).isEqualTo(4);
    }

    @Test
    void 复盘摘要与公司信息进入提示词并透传产出() {
        when(support.compact(any())).thenCallRealMethod();
        when(support.compactList(any())).thenCallRealMethod();
        JsonNode payload = mapper.createObjectNode().put("summary", "重点准备消息队列");
        when(support.run(eq(RoundBriefingAgent.SKILL), anyString(), eq(RoundBriefingAgent.MAX_TOKENS)))
                .thenReturn(payload);
        ObjectNode analysis = mapper.createObjectNode();
        analysis.putArray("focusPoints").add("Kafka 消息可靠性");
        ObjectNode company = mapper.createObjectNode();
        company.put("name", "字节跳动").put("industry", "互联网");
        ObjectNode summary = mapper.createObjectNode();
        summary.put("weak", "消息队列掌握不牢");

        JsonNode result = agent.roundBriefing(new AiCareerClient.BriefingCommand("u-1", "rd-1",
                analysis, null, List.of(summary), company));

        assertThat(result).isSameAs(payload);
        ArgumentCaptor<String> block = ArgumentCaptor.forClass(String.class);
        verify(support).run(eq(RoundBriefingAgent.SKILL), block.capture(), eq(RoundBriefingAgent.MAX_TOKENS));
        assertThat(block.getValue()).contains("Kafka 消息可靠性").contains("字节跳动").contains("消息队列掌握不牢");
    }
}
