package com.aiinterview.v2.ai.prepare;

import com.aiinterview.v2.ai.service.AiGateway;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.chat.request.json.JsonObjectSchema;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

@Service
public class PreparationAgent {
    private static final Logger log = LoggerFactory.getLogger(PreparationAgent.class);
    private static final String SYSTEM_PROMPT = """
            你是 AI 面试备战助手。用中文结合用户经历和目标，提供诚实、具体、可执行的建议。
            只能调用下方「当前可用工具」中列出的工具，禁止调用未列出的工具。
            结合工具返回的实际内容回答，不要虚构资料、来源、技能或已完成的计划。
            用户希望制定或完善备考安排、或信息已足够时，使用计划类工具生成结构化计划；缺少岗位、天数或薄弱项时先向用户澄清。
            工具最多连续调用三轮，之后直接总结。
            """;
    private static final int MAX_TOOL_ROUNDS = 3;

    private final AiGateway gateway;
    private final PreparationMcpClient mcp;
    private final ObjectMapper mapper;
    private final RestClient knowledgeClient;
    private final com.aiinterview.v2.ai.assistant.AgentToolRegistry registry;
    private final com.aiinterview.v2.ai.assistant.CustomToolExecutor executor;

    public PreparationAgent(AiGateway gateway, PreparationMcpClient mcp, ObjectMapper mapper,
                            RestClient.Builder restClientBuilder,
                            @Value("${ai.knowledge.service-url:http://localhost:8085}") String knowledgeServiceUrl,
                            @Value("${ai.security.internal-token:dev-only-secret-change-me-please}") String internalToken) {
        this(gateway, mcp, mapper, restClientBuilder, knowledgeServiceUrl, internalToken, null, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public PreparationAgent(AiGateway gateway, PreparationMcpClient mcp, ObjectMapper mapper,
                            RestClient.Builder restClientBuilder,
                            @Value("${ai.knowledge.service-url:http://localhost:8085}") String knowledgeServiceUrl,
                            @Value("${ai.security.internal-token:dev-only-secret-change-me-please}") String internalToken,
                            com.aiinterview.v2.ai.assistant.AgentToolRegistry registry,
                            com.aiinterview.v2.ai.assistant.CustomToolExecutor executor) {
        this.gateway = gateway;
        this.mcp = mcp;
        this.mapper = mapper;
        this.registry = registry;
        this.executor = executor;
        this.knowledgeClient = restClientBuilder.clone().baseUrl(knowledgeServiceUrl)
                .defaultHeader(com.aiinterview.v2.common.security.SecurityHeaders.INTERNAL_TOKEN, internalToken).build();
    }

    public Reply reply(String userId, List<ChatMessage> history) {
        com.aiinterview.v2.ai.assistant.AgentToolRegistry.Snapshot snapshot =
                registry == null ? null : registry.snapshot();
        List<ToolSpecification> tools = new ArrayList<>(snapshot == null
                ? builtInSpecifications()
                : snapshot.specifications(com.aiinterview.v2.ai.assistant.AgentToolCatalog.Scope.PREPARATION));
        if (snapshot == null || snapshot.find("search_public_interview_wiki") != null) {
            try {
                mcp.specification().ifPresent(specification -> {
                    tools.removeIf(tool -> tool.name().equals(specification.name()));
                    tools.add(specification);
                });
            } catch (Exception e) {
                log.warn("MCP 工具不可用，仅使用内置工具：{}", e.getMessage());
            }
        }
        String catalog = tools.stream()
                .map(tool -> "- " + tool.name() + "：" + tool.description())
                .collect(java.util.stream.Collectors.joining("\n"));
        List<ChatMessage> messages = new ArrayList<>();
        messages.add(dev.langchain4j.data.message.SystemMessage.from(
                SYSTEM_PROMPT + "\n\n当前可用工具：\n" + catalog));
        messages.addAll(history);
        var artifacts = mapper.createObjectNode();
        var sources = artifacts.putArray("sources");
        var invokedTools = artifacts.putArray("tools");
        AiMessage answer = null;

        for (int round = 0; round <= MAX_TOOL_ROUNDS; round++) {
            ChatResponse response = gateway.preparationModel().chat(messages, tools);
            answer = response.aiMessage();
            if (!answer.hasToolExecutionRequests()) break;
            if (round == MAX_TOOL_ROUNDS) {
                answer = AiMessage.from("工具调用已达到三轮上限，请根据已获取的信息作答。");
                break;
            }
            messages.add(answer);
            for (ToolExecutionRequest request : answer.toolExecutionRequests()) {
                String result = executeTool(request, userId, snapshot, sources, artifacts);
                invokedTools.add(request.name());
                messages.add(ToolExecutionResultMessage.from(request, result));
            }
        }
        return new Reply(answer == null || answer.text() == null ? "" : answer.text(), artifacts);
    }

    private List<ToolSpecification> builtInSpecifications() {
        JsonObjectSchema searchParameters = JsonObjectSchema.builder()
                .addStringProperty("query", "要搜索的面试主题、问题或技能")
                .required("query").build();
        JsonObjectSchema skillParameters = JsonObjectSchema.builder()
                .addStringProperty("id", "backend-interview 或 project-retrospective")
                .required("id").build();
        JsonObjectSchema planParameters = JsonObjectSchema.builder()
                .addStringProperty("role", "目标岗位")
                .addIntegerProperty("days", "备考天数")
                .addProperty("weaknesses", dev.langchain4j.model.chat.request.json.JsonArraySchema.builder()
                        .items(dev.langchain4j.model.chat.request.json.JsonStringSchema.builder().build()).build())
                .build();
        return List.of(
                ToolSpecification.builder().name("search_my_interview_materials")
                        .description("搜索当前用户自己的面试资料，并返回可引用的资料来源").parameters(searchParameters).build(),
                ToolSpecification.builder().name("load_preparation_skill")
                        .description("加载允许的面试准备技能文档").parameters(skillParameters).build(),
                ToolSpecification.builder().name("build_preparation_plan")
                        .description("根据岗位、备考天数和薄弱项生成结构化每日计划，字段不全时返回待澄清项")
                        .parameters(planParameters).build());
    }

    private String executeTool(ToolExecutionRequest request, String userId,
                               com.aiinterview.v2.ai.assistant.AgentToolRegistry.Snapshot snapshot,
                               com.fasterxml.jackson.databind.node.ArrayNode sources,
                               com.fasterxml.jackson.databind.node.ObjectNode artifacts) {
        try {
            JsonNode input = mapper.readTree(request.arguments() == null || request.arguments().isBlank()
                    ? "{}" : request.arguments());
            if (snapshot != null) {
                com.aiinterview.v2.ai.assistant.AgentToolRegistry.ResolvedTool resolved = snapshot.find(request.name());
                if (resolved == null) {
                    return "工具执行失败：未知工具或已在后台停用：" + request.name();
                }
                if (resolved.custom() != null) {
                    return executor.execute(resolved.custom(), userId, null, input).modelResult();
                }
            }
            return switch (request.name()) {
                case "search_my_interview_materials" -> searchMaterials(userId, input, sources);
                case "load_preparation_skill" -> loadSkill(input);
                case "build_preparation_plan" -> buildPlan(input, artifacts);
                case "search_public_interview_wiki" -> searchPublicWiki(input, sources);
                default -> "工具执行失败：未知工具：" + request.name();
            };
        } catch (Exception e) {
            return "工具执行失败：" + e.getMessage();
        }
    }

    private String searchMaterials(String userId, JsonNode input, com.fasterxml.jackson.databind.node.ArrayNode sources) {
        String query = input.path("query").asText("");
        if (query.isBlank()) return "请提供要搜索的面试主题或问题。";
        JsonNode response = knowledgeClient.post().uri("/internal/knowledge/search")
                .contentType(MediaType.APPLICATION_JSON).body(new SearchCommand(userId, query, 5))
                .retrieve().body(JsonNode.class);
        JsonNode hits = response == null ? null : response.path("data").path("hits");
        if (hits != null && hits.isArray()) {
            for (JsonNode hit : hits) {
                var source = sources.addObject();
                source.put("sourceId", hit.path("documentId").asText(hit.path("document_id").asText("")));
                source.put("title", hit.path("documentName").asText(hit.path("document_name").asText("")));
                source.put("content", hit.path("content").asText(""));
            }
        }
        try {
            return hits == null || !hits.isArray() || hits.isEmpty() ? "没有找到相关面试资料。" : mapper.writeValueAsString(hits);
        } catch (IOException e) {
            throw new IllegalStateException("Unable to serialize interview material search results", e);
        }
    }

    private String searchPublicWiki(JsonNode input, com.fasterxml.jackson.databind.node.ArrayNode sources) {
        String query = input.path("query").asText("");
        if (query.isBlank()) return "请提供要检索的面试主题或问题。";
        JsonNode hits = mcp.search(query);
        for (JsonNode hit : hits) {
            var source = sources.addObject();
            source.put("sourceId", hit.path("sourceId").asText(""));
            source.put("title", hit.path("title").asText(""));
            source.put("content", hit.path("content").asText(""));
        }
        return hits.isEmpty() ? "全局 Wiki 没有找到相关条目。" : hits.toString();
    }

    private String loadSkill(JsonNode input) throws IOException {
        String id = input.path("id").asText("");
        if (!List.of("backend-interview", "project-retrospective").contains(id)) {
            return "技能 id 仅允许 backend-interview 或 project-retrospective。";
        }
        String resource = "/skills/" + id + ".md";
        try (InputStream stream = PreparationAgent.class.getResourceAsStream(resource)) {
            if (stream != null) return new String(stream.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
        if ("backend-interview".equals(id)) {
            return "后端面试准备技能：复习缓存一致性、数据库索引与事务、并发控制、消息队列可靠性和服务治理。";
        }
        return "项目复盘技能：梳理项目背景、目标、个人职责、技术决策、遇到的挑战、结果指标与改进方向。";
    }

    private String buildPlan(JsonNode input, com.fasterxml.jackson.databind.node.ObjectNode artifacts) {
        String role = input.path("role").asText("").trim();
        JsonNode daysNode = input.get("days");
        JsonNode weaknesses = input.get("weaknesses");
        if (role.isBlank() || daysNode == null || !daysNode.canConvertToInt() || daysNode.asInt() < 1
                || weaknesses == null || !weaknesses.isArray() || weaknesses.isEmpty()) {
            return "需要补充以下信息后才能制定计划：" +
                    (role.isBlank() ? "目标岗位；" : "") +
                    (daysNode == null || !daysNode.canConvertToInt() || daysNode.asInt() < 1 ? "备考天数；" : "") +
                    (weaknesses == null || !weaknesses.isArray() || weaknesses.isEmpty() ? "薄弱项。" : "");
        }
        int days = daysNode.asInt();
        var plan = artifacts.putObject("plan");
        plan.put("role", role);
        plan.put("days", days);
        var stages = plan.putArray("stages");
        List<String> topics = new ArrayList<>();
        weaknesses.forEach(item -> { if (!item.asText().isBlank()) topics.add(item.asText()); });
        if (topics.isEmpty()) return "请至少提供一个具体薄弱项。";
        for (int day = 1; day <= days; day++) {
            String topic = topics.get((day - 1) % topics.size());
            var stage = stages.addObject();
            stage.put("day", day);
            stage.put("title", topic + "复习与练习");
            stage.putArray("tasks").add("围绕“" + topic + "”复习核心概念并整理易错点");
            for (String title : wikiTitles(topic)) {
                stage.withArray("tasks").add("阅读知识库资料《" + title + "》");
            }
            stage.putArray("questions").add("用自己的话解释“" + topic + "”，并回答一道相关面试题");
        }
        return plan.toString();
    }

    /** 工作流内的资料检索：为计划补充可追溯的参考来源。 */
    private List<String> wikiTitles(String topic) {
        try {
            List<String> titles = new ArrayList<>();
            for (JsonNode hit : mcp.search(topic)) {
                String title = hit.path("title").asText("");
                if (!title.isBlank() && !titles.contains(title)) {
                    titles.add(title);
                }
                if (titles.size() >= 2) break;
            }
            return titles;
        } catch (Exception e) {
            log.warn("备考计划检索资料失败：{}", e.getMessage());
            return List.of();
        }
    }

    private record SearchCommand(String userId, String query, int topK) { }

    public record Reply(String content, JsonNode artifacts) { }
}
