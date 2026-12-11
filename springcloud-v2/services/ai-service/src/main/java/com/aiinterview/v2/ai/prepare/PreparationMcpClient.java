package com.aiinterview.v2.ai.prepare;

import com.aiinterview.v2.common.security.SecurityHeaders;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.model.chat.request.json.JsonObjectSchema;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 以 MCP 客户端身份访问 knowledge-service 的 /internal/mcp：
 * initialize → tools/list 发现工具 → tools/call 调用工具。
 * 服务不可用时由调用方降级，不影响内置工具。
 */
@Component
public class PreparationMcpClient {
    private static final Logger log = LoggerFactory.getLogger(PreparationMcpClient.class);
    private static final String PROTOCOL_VERSION = "2025-06-18";
    private static final String TOOL_NAME = "search_public_interview_wiki";

    private final RestClient restClient;
    private final ObjectMapper mapper;
    private final AtomicLong requestIds = new AtomicLong();
    private final AtomicBoolean initialized = new AtomicBoolean();

    public PreparationMcpClient(RestClient.Builder restClientBuilder, ObjectMapper mapper,
                                @Value("${ai.knowledge.service-url:http://localhost:8085}") String knowledgeServiceUrl,
                                @Value("${ai.security.internal-token:dev-only-secret-change-me-please}") String internalToken) {
        this.restClient = restClientBuilder.clone().baseUrl(knowledgeServiceUrl)
                .defaultHeader(SecurityHeaders.INTERNAL_TOKEN, internalToken)
                .defaultHeader("Accept", "application/json, text/event-stream")
                .defaultHeader("MCP-Protocol-Version", PROTOCOL_VERSION)
                .build();
        this.mapper = mapper;
    }

    /** 通过 tools/list 发现公共 Wiki 检索工具，未暴露时返回空。 */
    public Optional<ToolSpecification> specification() {
        JsonNode tool = discoverTool();
        JsonObjectSchema parameters = JsonObjectSchema.builder()
                .addStringProperty("query", tool.path("inputSchema").at("/properties/query/description")
                        .asText("要检索的面试主题或问题"))
                .required("query")
                .build();
        return Optional.of(ToolSpecification.builder()
                .name(tool.path("name").asText())
                .description(tool.path("description").asText("检索全局面试知识 Wiki"))
                .parameters(parameters)
                .build());
    }

    /** 调用 MCP 工具，返回 sources 数组。 */
    public JsonNode search(String query) {
        var arguments = mapper.createObjectNode();
        arguments.put("query", query);
        var params = mapper.createObjectNode();
        params.put("name", TOOL_NAME);
        params.set("arguments", arguments);
        JsonNode result = request("tools/call", params);
        JsonNode sources = result.path("structuredContent").path("sources");
        if (sources.isMissingNode()) {
            JsonNode content = result.path("content");
            if (content.isArray() && !content.isEmpty()) {
                sources = readTree(content.get(0).path("text").asText()).path("sources");
            }
        }
        return sources.isArray() ? sources : mapper.createArrayNode();
    }

    private JsonNode discoverTool() {
        JsonNode tools = request("tools/list", mapper.createObjectNode()).path("tools");
        for (JsonNode tool : tools) {
            if (TOOL_NAME.equals(tool.path("name").asText())) {
                return tool;
            }
        }
        throw new IllegalStateException("MCP 未暴露工具：" + TOOL_NAME);
    }

    private void ensureInitialized() {
        if (initialized.get()) {
            return;
        }
        synchronized (this) {
            if (initialized.get()) {
                return;
            }
            var params = mapper.createObjectNode();
            params.put("protocolVersion", PROTOCOL_VERSION);
            params.set("capabilities", mapper.createObjectNode());
            params.putObject("clientInfo").put("name", "ai-interview-assistant").put("version", "1.0");
            request("initialize", params);
            restClient.post().uri("/internal/mcp")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("jsonrpc", "2.0", "method", "notifications/initialized"))
                    .retrieve().toBodilessEntity();
            initialized.set(true);
            log.info("MCP 会话已建立，工具：{}", TOOL_NAME);
        }
    }

    private JsonNode request(String method, JsonNode params) {
        ensureInitializedUnlessInitialize(method);
        long id = requestIds.incrementAndGet();
        var request = mapper.createObjectNode();
        request.put("jsonrpc", "2.0");
        request.put("id", id);
        request.put("method", method);
        request.set("params", params);
        JsonNode envelope = restClient.post().uri("/internal/mcp")
                .contentType(MediaType.APPLICATION_JSON)
                .body(request)
                .retrieve().body(JsonNode.class);
        if (envelope == null) {
            throw new IllegalStateException("MCP " + method + " 返回空响应");
        }
        if (envelope.hasNonNull("error")) {
            throw new IllegalStateException("MCP " + method + " 失败：" + envelope.path("error"));
        }
        return envelope.path("result");
    }

    private void ensureInitializedUnlessInitialize(String method) {
        if (!"initialize".equals(method)) {
            ensureInitialized();
        }
    }

    private JsonNode readTree(String json) {
        try {
            return mapper.readTree(json);
        } catch (Exception e) {
            throw new IllegalStateException("无法解析 MCP 工具结果", e);
        }
    }
}
