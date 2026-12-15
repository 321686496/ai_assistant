package com.aiinterview.v2.ai.career;

import com.aiinterview.v2.common.feign.client.AiCareerClient;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OnboardingPlanAgentTest {

    private CareerAgentSupport support;
    private OnboardingPlanAgent agent;
    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        support = mock(CareerAgentSupport.class);
        agent = new OnboardingPlanAgent(support);
    }

    @Test
    void offer与JD分析进入提示词并透传产出() {
        // compact 是无状态纯函数，让 mock 走真实实现以断言提示词里的内容
        when(support.compact(any())).thenCallRealMethod();
        JsonNode payload = mapper.createObjectNode().putArray("checklist").addObject()
                .put("item", "与 HR 确认报到时间").put("priority", "必须");
        when(support.run(eq(OnboardingPlanAgent.SKILL), anyString(), eq(OnboardingPlanAgent.MAX_TOKENS)))
                .thenReturn(payload);
        JsonNode offer = mapper.createObjectNode().put("id", "of-1").put("location", "北京");
        JsonNode analysis = mapper.createObjectNode().putArray("responsibilities").add("负责订单服务");

        JsonNode result = agent.onboardingPlan(
                new AiCareerClient.OnboardingPlanCommand("u-1", "of-1", offer, analysis));

        assertThat(result).isSameAs(payload);
        ArgumentCaptor<String> block = ArgumentCaptor.forClass(String.class);
        verify(support).run(eq(OnboardingPlanAgent.SKILL), block.capture(), eq(OnboardingPlanAgent.MAX_TOKENS));
        assertThat(block.getValue()).contains("of-1").contains("北京").contains("订单服务");
    }

    @Test
    void 无JD分析时提示词标注占位按通用岗位制定() {
        when(support.compact(any())).thenCallRealMethod();
        when(support.run(anyString(), anyString(), anyInt())).thenReturn(mapper.createObjectNode());
        JsonNode offer = mapper.createObjectNode().put("id", "of-1");

        agent.onboardingPlan(new AiCareerClient.OnboardingPlanCommand("u-1", "of-1", offer, null));

        ArgumentCaptor<String> block = ArgumentCaptor.forClass(String.class);
        verify(support).run(eq(OnboardingPlanAgent.SKILL), block.capture(), eq(OnboardingPlanAgent.MAX_TOKENS));
        assertThat(block.getValue()).contains(CareerAgentSupport.NO_INPUT);
    }
}
