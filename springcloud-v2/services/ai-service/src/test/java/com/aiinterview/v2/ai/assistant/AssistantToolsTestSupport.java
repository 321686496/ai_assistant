package com.aiinterview.v2.ai.assistant;

import com.aiinterview.v2.ai.assistant.entity.AssistantPendingAction;
import com.aiinterview.v2.ai.career.RoundBriefingAgent;
import com.aiinterview.v2.common.feign.client.CareerInternalClient;
import com.aiinterview.v2.common.feign.client.InterviewInternalClient;
import com.aiinterview.v2.common.feign.client.QuestionInternalClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.mockito.Mockito;
import org.springframework.web.client.RestClient;

import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;

/** 测试装配辅助：集中 mock 依赖并构造被测 AssistantTools。 */
final class AssistantToolsTestSupport {

    private AssistantToolsTestSupport() {
    }

    record CareerStub(CareerInternalClient client) {
    }

    record InterviewStub(InterviewInternalClient client) {
    }

    record ActionStub(AssistantActionService service) {
    }

    static CareerStub career() {
        return new CareerStub(mock(CareerInternalClient.class));
    }

    static InterviewStub interviews() {
        return new InterviewStub(mock(InterviewInternalClient.class));
    }

    /** 确认动作服务 mock：createPending 返回带 id 的实体，模拟落库成功。 */
    static ActionStub actions() {
        AssistantActionService service = mock(AssistantActionService.class);
        Mockito.when(service.createPending(any(), any(), any(), any(), any())).thenAnswer(invocation ->
                AssistantPendingAction.create(UUID.randomUUID().toString(),
                        invocation.getArgument(1), invocation.getArgument(0), invocation.getArgument(2),
                        "{}", "{}"));
        return new ActionStub(service);
    }

    static ObjectNode objectNode() {
        return new ObjectMapper().createObjectNode();
    }

    static ObjectNode nodeWith(String key, String value) {
        ObjectNode node = new ObjectMapper().createObjectNode();
        node.put(key, value);
        return node;
    }

    static AssistantTools tools() {
        return new AssistantTools(mock(CareerInternalClient.class), mock(QuestionInternalClient.class),
                mock(InterviewInternalClient.class), mock(AssistantActionService.class),
                mock(RoundBriefingAgent.class), new ObjectMapper(), RestClient.builder(),
                "http://localhost:8085", "test-token");
    }

    static AssistantTools tools(CareerInternalClient career, InterviewInternalClient interviews,
                                AssistantActionService actions) {
        return new AssistantTools(career, mock(QuestionInternalClient.class),
                interviews == null ? mock(InterviewInternalClient.class) : interviews,
                actions == null ? mock(AssistantActionService.class) : actions,
                mock(RoundBriefingAgent.class), new ObjectMapper(), RestClient.builder(),
                "http://localhost:8085", "test-token");
    }
}
