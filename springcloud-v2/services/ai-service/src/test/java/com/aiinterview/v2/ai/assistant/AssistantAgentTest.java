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

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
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

    /** 记录流式回调顺序，便于断言「思考 → 工具 → 正文」的事件序列。 */
    private static final class RecordingListener implements AssistantAgent.StreamListener {

        private final List<String> events = new ArrayList<>();

        @Override
        public void onThinkingDelta(String delta) {
            events.add("thinking:" + delta);
        }

        @Override
        public void onContentDelta(String delta) {
            events.add("content:" + delta);
        }

        @Override
        public void onToolStart(int seq, String name, JsonNode arguments) {
            events.add("tool_start:" + seq + ":" + name);
        }

        @Override
        public void onToolEnd(JsonNode call) {
            events.add("tool_end:" + call.path("seq").asInt() + ":" + call.path("name").asText());
        }
    }

    @Test
    void 流式原生模式按序回调思考工具与正文并落库思考与参考资料() throws Exception {
        AiGateway gateway = mock(AiGateway.class);
        AssistantTools tools = mock(AssistantTools.class);
        AssistantAgent agent = new AssistantAgent(gateway, configWithKey("sk-test"), tools, MAPPER,
                RestClient.builder());
        ToolExecutionRequest request = ToolExecutionRequest.builder().id("call-1")
                .name("search_knowledge").arguments("{\"query\":\"Java 线程池\"}").build();
        JsonNode references = MAPPER.readTree(
                "[{\"documentId\":\"d-1\",\"title\":\"Java 并发笔记\",\"snippet\":\"线程池参数\",\"score\":0.9}]");
        when(tools.execute(eq("u-1"), eq("s-1"), eq("search_knowledge"), any()))
                .thenReturn(new AssistantTools.ToolOutcome(true, "命中资料", "知识库命中 1 条",
                        null, null, references));
        when(gateway.chatWithToolsStream(anyList(), anyList(), any(), any()))
                .thenAnswer(invocation -> {
                    Consumer<String> onThinking = invocation.getArgument(3);
                    onThinking.accept("先检索知识库");
                    return AiMessage.from(List.of(request));
                })
                .thenAnswer(invocation -> {
                    Consumer<String> onDelta = invocation.getArgument(2);
                    Consumer<String> onThinking = invocation.getArgument(3);
                    onThinking.accept("整理答案");
                    onDelta.accept("线程池的");
                    onDelta.accept("核心参数有 7 个。");
                    return AiMessage.from("线程池的核心参数有 7 个。");
                });
        RecordingListener listener = new RecordingListener();

        AssistantAgent.Reply reply = agent.replyStream("u-1", "s-1",
                List.of(UserMessage.from("线程池有哪些参数")), "NATIVE", listener);

        assertThat(reply.content()).isEqualTo("线程池的核心参数有 7 个。");
        assertThat(listener.events).containsExactly(
                "thinking:先检索知识库",
                "tool_start:1:search_knowledge",
                "tool_end:1:search_knowledge",
                "thinking:整理答案",
                "content:线程池的",
                "content:核心参数有 7 个。");
        JsonNode call = reply.toolCalls().path("calls").get(0);
        assertThat(call.path("references").get(0).path("title").asText()).isEqualTo("Java 并发笔记");
        assertThat(reply.toolCalls().path("thinking").asText()).contains("先检索知识库").contains("整理答案");
        verify(gateway, never()).chatWithTools(anyList(), anyList());
    }

    @Test
    void 流式失败且未执行工具时回退非流式且只补发一次正文() {
        AiGateway gateway = mock(AiGateway.class);
        AssistantTools tools = mock(AssistantTools.class);
        AssistantAgent agent = new AssistantAgent(gateway, configWithKey("sk-test"), tools, MAPPER,
                RestClient.builder());
        when(gateway.chatWithToolsStream(anyList(), anyList(), any(), any()))
                .thenThrow(new AiGateway.AiUnavailableException("stream is not supported"));
        when(gateway.chatWithTools(anyList(), anyList())).thenReturn(AiMessage.from("回退回答"));
        RecordingListener listener = new RecordingListener();

        AssistantAgent.Reply reply = agent.replyStream("u-1", "s-1",
                List.of(UserMessage.from("你好")), "NATIVE", listener);

        assertThat(reply.content()).isEqualTo("回退回答");
        assertThat(listener.events).containsExactly("content:回退回答");
        verify(gateway, times(1)).chatWithTools(anyList(), anyList());
    }

    @Test
    void 已执行工具后流式失败不回退重跑避免副作用重复() {
        AiGateway gateway = mock(AiGateway.class);
        AssistantTools tools = mock(AssistantTools.class);
        AssistantAgent agent = new AssistantAgent(gateway, configWithKey("sk-test"), tools, MAPPER,
                RestClient.builder());
        ToolExecutionRequest request = ToolExecutionRequest.builder().id("call-1")
                .name("get_application_status").arguments("{}").build();
        when(gateway.chatWithToolsStream(anyList(), anyList(), any(), any()))
                .thenAnswer(invocation -> AiMessage.from(List.of(request)))
                .thenThrow(new AiGateway.AiUnavailableException("upstream broke"));
        when(tools.execute(eq("u-1"), eq("s-1"), eq("get_application_status"), any()))
                .thenReturn(new AssistantTools.ToolOutcome(true, "结果", "申请进度已获取", null, null));

        assertThatThrownBy(() -> agent.replyStream("u-1", "s-1",
                List.of(UserMessage.from("我的申请进度")), "NATIVE", new RecordingListener()))
                .isInstanceOf(AiGateway.AiUnavailableException.class);
        verify(gateway, never()).chatWithTools(anyList(), anyList());
        verify(tools, times(1)).execute(eq("u-1"), eq("s-1"), eq("get_application_status"), any());
    }

    @Test
    void 提示词协议流式时工具JSON不流给用户且普通回答增量下发() {
        AiGateway gateway = mock(AiGateway.class);
        AssistantTools tools = mock(AssistantTools.class);
        AssistantAgent agent = new AssistantAgent(gateway, configWithKey("sk-test"), tools, MAPPER,
                RestClient.builder());
        when(tools.specifications()).thenReturn(List.of());
        when(tools.execute(eq("u-1"), eq("s-1"), eq("get_application_status"), any()))
                .thenReturn(new AssistantTools.ToolOutcome(true, "结果", "申请进度已获取", null, null));
        String toolJson = "{\"tool_call\":{\"name\":\"get_application_status\",\"arguments\":{}}}";
        when(gateway.chatStream(anyString(), anyString(), anyInt(), anyDouble(), any(), any(), any()))
                .thenAnswer(invocation -> {
                    Consumer<String> onDelta = invocation.getArgument(5);
                    onDelta.accept(toolJson);
                    return toolJson;
                })
                .thenAnswer(invocation -> {
                    Consumer<String> onDelta = invocation.getArgument(5);
                    onDelta.accept("你目前有");
                    onDelta.accept(" 2 个申请。");
                    return "你目前有 2 个申请。";
                });
        RecordingListener listener = new RecordingListener();

        AssistantAgent.Reply reply = agent.replyStream("u-1", "s-1",
                List.of(UserMessage.from("我有几个申请")), "PROMPT", listener);

        assertThat(reply.content()).isEqualTo("你目前有 2 个申请。");
        assertThat(listener.events).containsExactly(
                "tool_start:1:get_application_status",
                "tool_end:1:get_application_status",
                "content:你目前有",
                "content: 2 个申请。");
    }

    @Test
    void 非流式原生调用把模型思考写入溯源() {
        AiGateway gateway = mock(AiGateway.class);
        AssistantTools tools = mock(AssistantTools.class);
        AssistantAgent agent = new AssistantAgent(gateway, configWithKey("sk-test"), tools, MAPPER,
                RestClient.builder());
        when(gateway.chatWithTools(anyList(), anyList()))
                .thenReturn(AiMessage.builder().text("直接回答").thinking("内部推理过程").build());

        AssistantAgent.Reply reply = agent.reply("u-1", "s-1",
                List.of(UserMessage.from("你好")), "NATIVE");

        assertThat(reply.content()).isEqualTo("直接回答");
        assertThat(reply.toolCalls().path("thinking").asText()).isEqualTo("内部推理过程");
    }
}
