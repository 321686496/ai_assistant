package com.aiinterview.v2.ai.assistant;

import com.aiinterview.v2.ai.service.AiConfigGroupService;
import com.aiinterview.v2.ai.service.AiConfigGroupService.ModelConfig;
import com.aiinterview.v2.ai.service.AiConfigGroupService.ModelRole;
import com.aiinterview.v2.ai.service.AiGateway;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.UserMessage;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.web.client.RestClient;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 双协议工具循环 + 轮数上限 + 无密钥规则式降级（合同见计划④ Produces 第 3/7 节）。 */
class AssistantAgentTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private AssistantAgent agentWithKey(AiConfigGroupService configService) {
        AiGateway gateway = mock(AiGateway.class);
        AssistantTools tools = AssistantToolsTestSupport.tools();
        return new AssistantAgent(gateway, configService, tools, MAPPER, RestClient.builder());
    }

    private AiConfigGroupService configWithKey(String apiKey) {
        AiConfigGroupService configService = mock(AiConfigGroupService.class);
        when(configService.modelConfig(ModelRole.chat))
                .thenReturn(new ModelConfig("https://api.openai.com/v1", apiKey, "gpt-4o-mini"));
        return configService;
    }

    @Test
    void 无密钥走规则式应答且不调模型不执行工具() {
        AiConfigGroupService configService = configWithKey("");
        AssistantAgent agent = agentWithKey(configService);
        AiGateway gateway = Mockito.mock(AiGateway.class);
        AssistantTools tools = Mockito.mock(AssistantTools.class);
        AssistantAgent ruleAgent = new AssistantAgent(gateway, configService, tools, MAPPER, RestClient.builder());

        AssistantAgent.Reply reply = ruleAgent.reply("u-1", "s-1",
                List.of(UserMessage.from("打开刷题页面")), "NATIVE");

        assertThat(reply.toolProtocol()).isEqualTo("NATIVE");
        assertThat(reply.content()).contains("/practice").contains("未配置模型密钥");
        assertThat(reply.toolCalls().path("rounds").asInt()).isZero();
        assertThat(reply.toolCalls().path("calls").isEmpty()).isTrue();
        verify(gateway, Mockito.never()).chatWithTools(anyList(), anyList());
        verify(gateway, Mockito.never()).chat(anyString(), anyString(), anyBoolean(), anyInt(), anyDouble(), any());
        Mockito.verifyNoInteractions(tools);
    }

    @Test
    void 无密钥非导航类指令返回固定降级文案() {
        AssistantAgent agent = agentWithKey(configWithKey(""));
        AssistantAgent.Reply reply = agent.reply("u-1", "s-1",
                List.of(UserMessage.from("帮我生成一套题")), "NATIVE");
        assertThat(reply.content()).contains("降级").contains("打开");
    }

    @Test
    void native模式执行工具并在下一轮回答() {
        AiGateway gateway = mock(AiGateway.class);
        AssistantTools tools = mock(AssistantTools.class);
        AiConfigGroupService configService = configWithKey("sk-test");
        AssistantAgent agent = new AssistantAgent(gateway, configService, tools, MAPPER, RestClient.builder());
        ToolExecutionRequest request = ToolExecutionRequest.builder().id("call-1")
                .name("get_application_status").arguments("{\"applicationId\":\"app-1\"}").build();
        when(gateway.chatWithTools(anyList(), anyList()))
                .thenReturn(AiMessage.from(List.of(request)))
                .thenReturn(AiMessage.from("你的申请当前处于 INTERVIEWING 阶段。"));
        when(tools.execute(eq("u-1"), eq("s-1"), eq("get_application_status"), any()))
                .thenReturn(new AssistantTools.ToolOutcome(true, "申请状态 INTERVIEWING",
                        "申请 INTERVIEWING，含 2 个轮次", null, null));

        AssistantAgent.Reply reply = agent.reply("u-1", "s-1",
                List.of(UserMessage.from("我的申请进展如何")), "NATIVE");

        assertThat(reply.content()).isEqualTo("你的申请当前处于 INTERVIEWING 阶段。");
        assertThat(reply.toolCalls().path("rounds").asInt()).isEqualTo(1);
        JsonNode call = reply.toolCalls().path("calls").get(0);
        assertThat(call.path("name").asText()).isEqualTo("get_application_status");
        assertThat(call.path("ok").asBoolean()).isTrue();
        assertThat(call.path("summary").asText()).contains("INTERVIEWING");
        assertThat(call.path("pendingActionId").isNull()).isTrue();
        assertThat(call.path("durationMs").isNumber()).isTrue();
    }

    @Test
    void 达到工具轮数上限后不再执行新工具() {
        AiGateway gateway = mock(AiGateway.class);
        AssistantTools tools = mock(AssistantTools.class);
        AssistantAgent agent = new AssistantAgent(gateway, configWithKey("sk-test"), tools, MAPPER,
                RestClient.builder());
        ToolExecutionRequest request = ToolExecutionRequest.builder().id("call-x")
                .name("search_knowledge").arguments("{\"query\":\"Java\"}").build();
        when(gateway.chatWithTools(anyList(), anyList()))
                .thenAnswer(invocation -> AiMessage.from(List.of(request)));
        when(tools.execute(anyString(), anyString(), anyString(), any()))
                .thenReturn(new AssistantTools.ToolOutcome(true, "命中资料", "知识库命中 1 条", null, null));

        AssistantAgent.Reply reply = agent.reply("u-1", "s-1",
                List.of(UserMessage.from("继续搜")), "NATIVE");

        assertThat(reply.content()).contains("上限");
        verify(gateway, times(AssistantAgent.MAX_TOOL_ROUNDS + 1)).chatWithTools(anyList(), anyList());
        verify(tools, times(AssistantAgent.MAX_TOOL_ROUNDS)).execute(anyString(), anyString(), anyString(), any());
    }

    @Test
    void prompt协议解析tool_callJSON并执行() {
        AiGateway gateway = mock(AiGateway.class);
        AssistantTools tools = mock(AssistantTools.class);
        AssistantAgent agent = new AssistantAgent(gateway, configWithKey("sk-test"), tools, MAPPER,
                RestClient.builder());
        when(gateway.chat(anyString(), anyString(), eq(false), anyInt(), anyDouble(), any()))
                .thenReturn("{\"tool_call\":{\"name\":\"get_position\",\"arguments\":{\"positionId\":\"p-1\"}}}",
                        "这是 JD 的核心考察点……");
        when(tools.execute(eq("u-1"), eq("s-1"), eq("get_position"), any()))
                .thenReturn(new AssistantTools.ToolOutcome(true, "JD 内容", "职位已获取", null, null));

        AssistantAgent.Reply reply = agent.reply("u-1", "s-1",
                List.of(UserMessage.from("这个职位考什么")), "PROMPT");

        assertThat(reply.content()).isEqualTo("这是 JD 的核心考察点……");
        assertThat(reply.toolProtocol()).isEqualTo("PROMPT");
        assertThat(reply.toolCalls().path("calls").get(0).path("name").asText()).isEqualTo("get_position");
    }

    @Test
    void native工具不支持异常时降级prompt协议() {
        AiGateway gateway = mock(AiGateway.class);
        AssistantTools tools = mock(AssistantTools.class);
        AssistantAgent agent = new AssistantAgent(gateway, configWithKey("sk-test"), tools, MAPPER,
                RestClient.builder());
        when(gateway.chatWithTools(anyList(), anyList()))
                .thenThrow(new AiGateway.AiUnavailableException("400 Bad Request: tools is not supported"));
        when(gateway.chat(anyString(), anyString(), eq(false), anyInt(), anyDouble(), any()))
                .thenReturn("直接回答，无需工具。");

        AssistantAgent.Reply reply = agent.reply("u-1", "s-1",
                List.of(UserMessage.from("你好")), "NATIVE");

        assertThat(reply.toolProtocol()).isEqualTo("PROMPT");
        assertThat(reply.content()).isEqualTo("直接回答，无需工具。");
        assertThat(reply.toolCalls().path("rounds").asInt()).isZero();
    }
}
