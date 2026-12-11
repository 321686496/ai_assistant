package com.aiinterview.v2.knowledge.mcp;

import com.aiinterview.v2.knowledge.dto.SearchView;
import com.aiinterview.v2.knowledge.service.WikiService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Set;

/**
 * MCP（Model Context Protocol）服务端入口，暴露只读的全局 Wiki 检索工具。
 * 由 /internal/** 的内部令牌过滤器保护，只返回公共 Wiki，不接触用户私有文档。
 */
@RestController
@RequestMapping("/internal/mcp")
public class WikiMcpController {

    private static final String PROTOCOL_VERSION = "2025-06-18";
    private static final String TOOL_NAME = "search_public_interview_wiki";
    private static final int DEFAULT_TOP_K = 5;

    private final WikiService wiki;
    private final ObjectMapper mapper;

    public WikiMcpController(WikiService wiki, ObjectMapper mapper) {
        this.wiki = wiki;
        this.mapper = mapper;
    }

    @PostMapping
    public ResponseEntity<JsonNode> rpc(@RequestBody JsonNode request) {
        JsonNode id = request.get("id");
        if (id == null || id.isNull()) {
            // 通知类消息（如 notifications/initialized）无需响应体
            return ResponseEntity.accepted().build();
        }
        String method = request.path("method").asText("");
        return switch (method) {
            case "initialize" -> ResponseEntity.ok(success(id, initialize(request.path("params"))));
            case "ping" -> ResponseEntity.ok(success(id, mapper.createObjectNode()));
            case "tools/list" -> ResponseEntity.ok(success(id, tools()));
            case "tools/call" -> toolsCall(id, request.path("params"));
            default -> ResponseEntity.ok(error(id, -32601, "Method not found: " + method));
        };
    }

    private ObjectNode initialize(JsonNode params) {
        String version = params.path("protocolVersion").asText("");
        ObjectNode result = mapper.createObjectNode();
        result.put("protocolVersion", version.isBlank() ? PROTOCOL_VERSION : version);
        result.putObject("capabilities").putObject("tools");
        result.putObject("serverInfo").put("name", "ai-interview-knowledge").put("version", "1.0");
        return result;
    }

    private ObjectNode tools() {
        ObjectNode query = mapper.createObjectNode();
        query.put("type", "string");
        query.put("description", "要检索的面试主题或问题");
        ObjectNode properties = mapper.createObjectNode();
        properties.set("query", query);
        ObjectNode schema = mapper.createObjectNode();
        schema.put("type", "object");
        schema.set("properties", properties);
        schema.putArray("required").add("query");
        schema.put("additionalProperties", false);

        ObjectNode tool = mapper.createObjectNode();
        tool.put("name", TOOL_NAME);
        tool.put("description", "检索全局面试知识 Wiki（公共资料），返回带来源的条目正文");
        tool.set("inputSchema", schema);

        ObjectNode result = mapper.createObjectNode();
        result.putArray("tools").add(tool);
        return result;
    }

    private ResponseEntity<JsonNode> toolsCall(JsonNode id, JsonNode params) {
        if (!TOOL_NAME.equals(params.path("name").asText(""))) {
            return ResponseEntity.ok(error(id, -32602, "Unknown tool"));
        }
        JsonNode arguments = params.path("arguments");
        Set<String> allowed = Set.of("query");
        var names = arguments.fieldNames();
        while (names.hasNext()) {
            if (!allowed.contains(names.next())) {
                // 拒绝额外参数，避免调用方夹带 userId 等私有上下文
                return ResponseEntity.ok(error(id, -32602, "Invalid arguments: 只允许 query"));
            }
        }
        String query = arguments.path("query").asText("").trim();
        if (query.isEmpty()) {
            return ResponseEntity.ok(error(id, -32602, "Invalid arguments: query 不能为空"));
        }
        SearchView view = wiki.search(query, DEFAULT_TOP_K);
        ObjectNode structured = mapper.createObjectNode();
        ArrayNode sources = structured.putArray("sources");
        List<SearchView.Hit> hits = view == null || view.hits() == null ? List.of() : view.hits();
        for (SearchView.Hit hit : hits) {
            ObjectNode source = sources.addObject();
            source.put("sourceId", hit.documentId());
            source.put("title", hit.documentName());
            source.put("heading", hit.heading());
            source.put("content", hit.content());
            source.put("score", hit.score());
        }

        ObjectNode text = mapper.createObjectNode();
        text.put("type", "text");
        text.put("text", structured.toString());
        ObjectNode result = mapper.createObjectNode();
        result.putArray("content").add(text);
        result.set("structuredContent", structured);
        return ResponseEntity.ok(success(id, result));
    }

    private ObjectNode success(JsonNode id, JsonNode result) {
        ObjectNode envelope = mapper.createObjectNode();
        envelope.put("jsonrpc", "2.0");
        envelope.set("id", id);
        envelope.set("result", result);
        return envelope;
    }

    private ObjectNode error(JsonNode id, int code, String message) {
        ObjectNode envelope = mapper.createObjectNode();
        envelope.put("jsonrpc", "2.0");
        envelope.set("id", id);
        ObjectNode error = envelope.putObject("error");
        error.put("code", code);
        error.put("message", message);
        return envelope;
    }
}
