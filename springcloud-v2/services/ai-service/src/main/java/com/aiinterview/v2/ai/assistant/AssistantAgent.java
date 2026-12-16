package com.aiinterview.v2.ai.assistant;

import com.aiinterview.v2.ai.service.AiConfigGroupService;
import com.aiinterview.v2.ai.service.AiConfigGroupService.ModelConfig;
import com.aiinterview.v2.ai.service.AiConfigGroupService.ModelRole;
import com.aiinterview.v2.ai.service.AiGateway;
import com.aiinterview.v2.ai.service.JsonExtract;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.data.message.UserMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 全局智能体工具循环（对齐 prepare 包 PreparationAgent 模式，上限 5 轮）。
 * 协议：NATIVE（AiGateway.chatWithTools 原生工具规范）→ 网关不支持工具时按会话永久降级
 * PROMPT（系统提示词注入 JSON 指令协议 + JsonExtract 解析 tool_call）→ 无模型密钥时规则式
 * 应答（仅"打开 XX 页面"类指令提示，不发起模型调用）。工具异常一律转文本回填，会话不中断。
 */
@Service
public class AssistantAgent {

    private static final Logger log = LoggerFactory.getLogger(AssistantAgent.class);
    /** 工具循环轮数上限（合同见计划④ Global Constraints）。 */
    public static final int MAX_TOOL_ROUNDS = 5;
    public static final String AI_DOWN_REPLY = "AI 服务暂时不可用，请稍后重试。";
    public static final String TOOL_ROUND_LIMIT_REPLY = "工具调用已达到 " + MAX_TOOL_ROUNDS
            + " 轮上限，请根据已获取的信息直接回答。";
    /** 历史正文注入提示词协议时的字符预算。 */
    private static final int MAX_HISTORY_CHARS = 40_000;
    private static final String BUILTIN_SYSTEM_PROMPT = """
            你是 AI 求职与备考助手。用中文回答求职全流程与系统使用问题；结合工具返回的真实数据回答，
            禁止编造用户不存在的数据。工具失败时如实告知并给出下一步建议。
            """;
    private static final String PROMPT_PROTOCOL_INSTRUCTIONS = """

            —— 工具调用协议（必须遵守）——
            当需要调用工具时，只输出一个 JSON 对象，不要输出任何其他文字：
            {"tool_call": {"name": "工具名", "arguments": {…参数…}}}
            系统会执行工具并返回结果，之后你可以继续调用工具或直接回答。
            不需要工具时，直接用中文回答，不要输出 JSON。
            """;

    private final AiGateway gateway;
    private final AiConfigGroupService configService;
    private final AssistantTools tools;
    private final ObjectMapper mapper;
    private final String systemPrompt;

    public AssistantAgent(AiGateway gateway, AiConfigGroupService configService, AssistantTools tools,
                          ObjectMapper mapper, RestClient.Builder restClientBuilder) {
        // restClientBuilder 仅用于与其他 Agent 构造签名对齐（模型调用统一收口 AiGateway，本类不直连）
        this.gateway = gateway;
        this.configService = configService;
        this.tools = tools;
        this.mapper = mapper;
        this.systemPrompt = loadSystemPrompt();
    }

    public record Reply(String content, JsonNode toolCalls, String toolProtocol) {
    }

    public Reply reply(String userId, String sessionId, List<ChatMessage> history, String toolProtocol) {
        if (modelKeyMissing()) {
            return ruleReply(history);
        }
        if ("PROMPT".equals(toolProtocol)) {
            return promptLoop(userId, sessionId, history);
        }
        try {
            return nativeLoop(userId, sessionId, history);
        } catch (AiGateway.AiUnavailableException e) {
            if (toolUnsupported(e)) {
                log.warn("网关不支持原生工具调用，会话 {} 永久降级 PROMPT 协议: {}", sessionId, e.getMessage());
                return promptLoop(userId, sessionId, history);
            }
            throw e;
        }
    }

    // ---------- 原生工具协议（LangChain4j ToolSpecification） ----------

    private Reply nativeLoop(String userId, String sessionId, List<ChatMessage> history) {
        ObjectNode trace = emptyTrace();
        ArrayNode calls = (ArrayNode) trace.path("calls");
        List<ChatMessage> messages = new ArrayList<>();
        messages.add(SystemMessage.from(systemPrompt));
        messages.addAll(history);
        int seq = 0;
        for (int round = 0; round <= MAX_TOOL_ROUNDS; round++) {
            AiMessage answer = gateway.chatWithTools(messages, tools.specifications());
            if (answer == null) {
                return new Reply("", trace, "NATIVE");
            }
            if (!answer.hasToolExecutionRequests()) {
                return new Reply(answer.text() == null ? "" : answer.text(), trace, "NATIVE");
            }
            if (round == MAX_TOOL_ROUNDS) {
                // 达到上限：不再执行新工具，以固定文案收尾（防死循环与预算失控）
                return new Reply(TOOL_ROUND_LIMIT_REPLY, trace, "NATIVE");
            }
            trace.put("rounds", round + 1);
            messages.add(answer);
            for (ToolExecutionRequest request : answer.toolExecutionRequests()) {
                seq++;
                JsonNode arguments = parseArguments(request.arguments());
                long start = System.currentTimeMillis();
                AssistantTools.ToolOutcome outcome = executeTool(userId, sessionId, request);
                recordCall(calls, seq, request.name(), arguments, outcome, System.currentTimeMillis() - start);
                messages.add(ToolExecutionResultMessage.from(request, outcome.modelResult()));
            }
        }
        return new Reply(TOOL_ROUND_LIMIT_REPLY, trace, "NATIVE");
    }

    // ---------- 提示词 JSON 指令协议（兼容不支持工具调用的模型/网关） ----------

    private Reply promptLoop(String userId, String sessionId, List<ChatMessage> history) {
        ObjectNode trace = emptyTrace();
        ArrayNode calls = (ArrayNode) trace.path("calls");
        String system = systemPrompt + "\n\n可用工具：\n" + toolCatalog() + PROMPT_PROTOCOL_INSTRUCTIONS;
        List<ChatMessage> context = history == null ? List.of() : history;
        int seq = 0;
        for (int round = 0; round <= MAX_TOOL_ROUNDS; round++) {
            String content = gateway.chat(system, renderPlain(context), false, 1800, 0.3, null);
            JsonNode call = parseToolCall(content);
            if (call == null) {
                return new Reply(content == null ? "" : content.trim(), trace, "PROMPT");
            }
            if (round == MAX_TOOL_ROUNDS) {
                return new Reply(TOOL_ROUND_LIMIT_REPLY, trace, "PROMPT");
            }
            trace.put("rounds", round + 1);
            seq++;
            String name = call.path("name").asText("");
            JsonNode arguments = call.path("arguments");
            if (arguments.isMissingNode() || !arguments.isObject()) {
                arguments = mapper.createObjectNode();
            }
            long start = System.currentTimeMillis();
            AssistantTools.ToolOutcome outcome;
            try {
                outcome = tools.execute(userId, sessionId, name, arguments);
            } catch (Exception e) {
                outcome = new AssistantTools.ToolOutcome(false, "工具执行失败：" + e.getMessage(),
                        "工具执行失败", null, null);
            }
            recordCall(calls, seq, name, arguments, outcome, System.currentTimeMillis() - start);
            // 工具结果以「助手指令 + 用户回填」的形式续写上下文，供下一轮模型判断是否继续调用
            List<ChatMessage> next = new ArrayList<>(context);
            next.add(AiMessage.from(content));
            next.add(UserMessage.from("工具 " + name + " 返回结果：\n" + outcome.modelResult()));
            context = next;
        }
        return new Reply(TOOL_ROUND_LIMIT_REPLY, trace, "PROMPT");
    }

    // ---------- 无密钥规则式降级 ----------

    private boolean modelKeyMissing() {
        ModelConfig config = configService.modelConfig(ModelRole.chat);
        return config == null || config.apiKey() == null || config.apiKey().isBlank();
    }

    private Reply ruleReply(List<ChatMessage> history) {
        ObjectNode trace = emptyTrace();
        return new Reply(RuleNavigator.navigate(lastUserText(history)), trace, "NATIVE");
    }

    /** 规则式导航：页面关键词命中即给路径（误命中成本低）；未命中给固定降级文案。 */
    static final class RuleNavigator {

        private static final Map<String, String> PAGES = new LinkedHashMap<>();

        static {
            PAGES.put("管道", "/pipeline");
            PAGES.put("职位", "/positions");
            PAGES.put("简历", "/resumes");
            PAGES.put("面试准备", "/interview-prep");
            PAGES.put("offer", "/offers");
            PAGES.put("入职", "/onboarding");
            PAGES.put("刷题", "/practice");
            PAGES.put("错题", "/review");
            PAGES.put("知识库", "/knowledge");
            PAGES.put("模拟面试", "/live");
        }

        static String navigate(String content) {
            String normalized = content == null ? "" : content.trim().toLowerCase();
            for (Map.Entry<String, String> entry : PAGES.entrySet()) {
                if (normalized.contains(entry.getKey().toLowerCase())) {
                    return "已为你定位「" + entry.getKey() + "」页面：" + entry.getValue()
                            + "（请在网页端打开）。当前未配置模型密钥，其他操作暂不可用。";
                }
            }
            return "当前未配置模型密钥，AI 助手处于降级模式：仅支持\"打开 XX 页面\"类指令，"
                    + "例如\"打开刷题页面\"或\"查看我的管道\"。";
        }
    }

    // ---------- 内部工具 ----------

    private AssistantTools.ToolOutcome executeTool(String userId, String sessionId, ToolExecutionRequest request) {
        try {
            return tools.execute(userId, sessionId, request.name(), parseArguments(request.arguments()));
        } catch (Exception e) {
            return new AssistantTools.ToolOutcome(false, "工具执行失败：" + e.getMessage(),
                    "工具执行失败", null, null);
        }
    }

    private JsonNode parseToolCall(String content) {
        String json = JsonExtract.extract(content);
        if (json == null) {
            return null;
        }
        try {
            JsonNode call = mapper.readTree(json).path("tool_call");
            if (!call.isObject() || call.path("name").asText("").isBlank()) {
                return null;
            }
            return call;
        } catch (Exception e) {
            return null;
        }
    }

    private JsonNode parseArguments(String arguments) {
        try {
            JsonNode node = mapper.readTree(arguments == null || arguments.isBlank() ? "{}" : arguments);
            return node.isObject() ? node : mapper.createObjectNode();
        } catch (Exception e) {
            return mapper.createObjectNode();
        }
    }

    /** 溯源记录（键恒存在，结构 = Produces 第 3 节合同）。 */
    private void recordCall(ArrayNode calls, int seq, String name, JsonNode arguments,
                            AssistantTools.ToolOutcome outcome, long durationMs) {
        ObjectNode call = calls.addObject();
        call.put("seq", seq);
        call.put("name", name);
        call.set("arguments", arguments == null ? mapper.createObjectNode() : arguments);
        call.put("ok", outcome != null && outcome.ok());
        call.put("summary", outcome == null || outcome.summary() == null ? "" : outcome.summary());
        call.put("durationMs", durationMs);
        if (outcome != null && outcome.pendingActionId() != null) {
            call.put("pendingActionId", outcome.pendingActionId());
            call.set("preview", outcome.preview());
        } else {
            call.putNull("pendingActionId");
            call.putNull("preview");
        }
    }

    private ObjectNode emptyTrace() {
        ObjectNode trace = mapper.createObjectNode();
        trace.put("rounds", 0);
        trace.putArray("calls");
        return trace;
    }

    private String toolCatalog() {
        StringBuilder catalog = new StringBuilder();
        List<dev.langchain4j.agent.tool.ToolSpecification> specifications = tools.specifications();
        if (specifications != null) {
            specifications.forEach(specification ->
                    catalog.append("- ").append(specification.name()).append("：")
                            .append(specification.description()).append("\n"));
        }
        return catalog.toString();
    }

    private String renderPlain(List<ChatMessage> history) {
        StringBuilder text = new StringBuilder();
        for (ChatMessage message : history) {
            if (message instanceof UserMessage userMessage) {
                text.append("用户：").append(userMessage.singleText()).append("\n\n");
            } else if (message instanceof AiMessage aiMessage && aiMessage.text() != null
                    && !aiMessage.text().isBlank()) {
                text.append("助手：").append(aiMessage.text()).append("\n\n");
            }
        }
        return truncate(text.toString(), MAX_HISTORY_CHARS);
    }

    private String lastUserText(List<ChatMessage> history) {
        String last = "";
        if (history == null) {
            return last;
        }
        for (ChatMessage message : history) {
            if (message instanceof UserMessage userMessage) {
                last = userMessage.singleText();
            }
        }
        return last;
    }

    private boolean toolUnsupported(AiGateway.AiUnavailableException e) {
        String message = String.valueOf(e.getMessage()).toLowerCase();
        return message.contains("tool") || message.contains("function")
                || message.contains("不支持") || message.contains("unknown");
    }

    /** 提示词模板缺失时回落内置文案（会话必须始终可用，区别于 career 组的 422 语义）。 */
    private String loadSystemPrompt() {
        try (InputStream stream = new ClassPathResource("skills/assistant-system.md").getInputStream()) {
            String prompt = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
            return prompt.isBlank() ? BUILTIN_SYSTEM_PROMPT : prompt;
        } catch (Exception e) {
            log.warn("assistant-system.md 加载失败，使用内置兜底提示词: {}", e.getMessage());
            return BUILTIN_SYSTEM_PROMPT;
        }
    }

    /** 文本截断（CareerAgentSupport.truncate 为 career 包内包级方法，跨包不可见，此处等价自实现）。 */
    private static String truncate(String text, int maxChars) {
        String value = text == null ? "" : text;
        return value.length() <= maxChars ? value : value.substring(0, maxChars);
    }
}
