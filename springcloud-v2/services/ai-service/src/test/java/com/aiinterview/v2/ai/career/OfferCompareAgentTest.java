package com.aiinterview.v2.ai.career;

import com.aiinterview.v2.common.feign.client.AiCareerClient;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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

class OfferCompareAgentTest {

    private CareerAgentSupport support;
    private OfferCompareAgent agent;
    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        support = mock(CareerAgentSupport.class);
        agent = new OfferCompareAgent(support);
    }

    @Test
    void offer列表与偏好进入提示词并透传产出() {
        // compact / compactList 是无状态纯函数，让 mock 走真实实现以断言提示词里的内容
        when(support.compactList(any())).thenCallRealMethod();
        when(support.compact(any())).thenCallRealMethod();
        JsonNode payload = mapper.createObjectNode().put("verdict", "倾向 Offer A");
        when(support.run(eq(OfferCompareAgent.SKILL), anyString(), eq(OfferCompareAgent.MAX_TOKENS)))
                .thenReturn(payload);
        JsonNode offerA = mapper.createObjectNode().put("id", "of-1").put("baseSalary", "28k");
        JsonNode offerB = mapper.createObjectNode().put("id", "of-2").put("baseSalary", "30000");

        JsonNode result = agent.compareOffers(new AiCareerClient.OfferCompareCommand("u-1",
                List.of(offerA, offerB), null));

        assertThat(result).isSameAs(payload);
        ArgumentCaptor<String> block = ArgumentCaptor.forClass(String.class);
        verify(support).run(eq(OfferCompareAgent.SKILL), block.capture(), eq(OfferCompareAgent.MAX_TOKENS));
        assertThat(block.getValue()).contains("of-1").contains("28k").contains("30000")
                .contains(CareerAgentSupport.NO_INPUT);
    }

    @Test
    void 用户偏好进入提示词() {
        when(support.compactList(any())).thenCallRealMethod();
        when(support.compact(any())).thenCallRealMethod();
        when(support.run(anyString(), anyString(), anyInt())).thenReturn(mapper.createObjectNode());
        JsonNode preference = mapper.createObjectNode().put("priority", "薪资").put("notes", "希望通勤 40 分钟内");

        agent.compareOffers(new AiCareerClient.OfferCompareCommand("u-1",
                List.of(mapper.createObjectNode().put("id", "of-1"),
                        mapper.createObjectNode().put("id", "of-2")), preference));

        ArgumentCaptor<String> block = ArgumentCaptor.forClass(String.class);
        verify(support).run(eq(OfferCompareAgent.SKILL), block.capture(), eq(OfferCompareAgent.MAX_TOKENS));
        assertThat(block.getValue()).contains("薪资").contains("通勤 40 分钟内");
    }
}
