package com.aiinterview.v2.ai.prepare;

import com.aiinterview.v2.ai.service.AiGateway;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.response.ChatResponse;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PreparationAgentTest {
    @Test
    void returnsSkillWithTheModelsToolCallId() {
        AiGateway gateway = mock(AiGateway.class);
        PreparationMcpClient mcp = mock(PreparationMcpClient.class);
        when(mcp.specification()).thenReturn(Optional.empty());
        var call = ToolExecutionRequest.builder().id("call-skill").name("load_preparation_skill")
                .arguments("{\"id\":\"backend-interview\"}").build();
        when(gateway.preparationModel()).thenReturn((messages, tools) -> {
            ChatMessage last = messages.getLast();
            if (last instanceof UserMessage) {
                assertThat(tools).anyMatch(tool -> tool.name().equals("load_preparation_skill"));
                return ChatResponse.builder().aiMessage(AiMessage.from(List.of(call))).build();
            }
            assertThat(last).isInstanceOfSatisfying(ToolExecutionResultMessage.class, result -> {
                assertThat(result.id()).isEqualTo("call-skill");
                assertThat(result.text()).contains("缓存");
            });
            return ChatResponse.builder().aiMessage(AiMessage.from("先复习缓存一致性")).build();
        });
        var agent = new PreparationAgent(gateway, mcp, new ObjectMapper(), RestClient.builder(),
                "http://localhost:8085", "test-token");
        var reply = agent.reply("user-1", List.of(UserMessage.from("如何准备后端面试？")));
        assertThat(reply.content()).isEqualTo("先复习缓存一致性");
        assertThat(reply.artifacts().path("tools").get(0).asText()).isEqualTo("load_preparation_skill");
    }
}
