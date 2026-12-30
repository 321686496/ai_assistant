package com.aiinterview.v2.ai.assistant;

import com.aiinterview.v2.common.error.BusinessException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.model.chat.request.json.JsonArraySchema;
import dev.langchain4j.model.chat.request.json.JsonBooleanSchema;
import dev.langchain4j.model.chat.request.json.JsonEnumSchema;
import dev.langchain4j.model.chat.request.json.JsonIntegerSchema;
import dev.langchain4j.model.chat.request.json.JsonNumberSchema;
import dev.langchain4j.model.chat.request.json.JsonObjectSchema;
import dev.langchain4j.model.chat.request.json.JsonSchemaElement;
import dev.langchain4j.model.chat.request.json.JsonStringSchema;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/** 将后台维护的 JSON Schema 文本转换为 LangChain4j ToolSpecification。 */
public final class JsonSchemaCodec {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final int MAX_PROPERTIES = 32;
    private static final int MAX_DEPTH = 6;

    private JsonSchemaCodec() {
    }

    public static ToolSpecification toSpecification(String name, String description, String schemaJson) {
        JsonNode root = parseObject(schemaJson, "参数 Schema");
        return ToolSpecification.builder()
                .name(name)
                .description(description)
                .parameters(toObjectSchema(root, 0))
                .build();
    }

    public static JsonObjectSchema toObjectSchema(JsonNode node, int depth) {
        if (depth > MAX_DEPTH) {
            throw BusinessException.badRequest("INVALID_TOOL_SCHEMA", "参数 Schema 嵌套层级过深");
        }
        JsonObjectSchema.Builder builder = JsonObjectSchema.builder();
        if (node.hasNonNull("description")) {
            builder.description(node.path("description").asText());
        }
        JsonNode properties = node.path("properties");
        if (!properties.isMissingNode() && !properties.isObject()) {
            throw BusinessException.badRequest("INVALID_TOOL_SCHEMA", "properties 必须是 JSON 对象");
        }
        int count = 0;
        if (properties.isObject()) {
            Iterator<Map.Entry<String, JsonNode>> fields = properties.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> entry = fields.next();
                if (++count > MAX_PROPERTIES) {
                    throw BusinessException.badRequest("INVALID_TOOL_SCHEMA", "参数个数不能超过 " + MAX_PROPERTIES);
                }
                builder.addProperty(entry.getKey(), toElement(entry.getValue(), depth + 1));
            }
        }
        JsonNode required = node.path("required");
        if (required.isArray()) {
            List<String> names = new ArrayList<>();
            required.forEach(item -> names.add(item.asText()));
            if (!names.isEmpty()) {
                builder.required(names);
            }
        }
        return builder.build();
    }

    private static JsonSchemaElement toElement(JsonNode node, int depth) {
        if (depth > MAX_DEPTH || !node.isObject()) {
            throw BusinessException.badRequest("INVALID_TOOL_SCHEMA", "参数定义不合法");
        }
        String description = node.hasNonNull("description") ? node.path("description").asText() : null;
        JsonNode enumValues = node.path("enum");
        if (enumValues.isArray() && !enumValues.isEmpty()) {
            List<String> values = new ArrayList<>();
            enumValues.forEach(item -> values.add(item.asText()));
            JsonEnumSchema.Builder builder = JsonEnumSchema.builder().enumValues(values);
            if (description != null) builder.description(description);
            return builder.build();
        }
        String type = node.path("type").asText("string");
        return switch (type) {
            case "object" -> toObjectSchema(node, depth);
            case "array" -> {
                JsonArraySchema.Builder builder = JsonArraySchema.builder();
                if (description != null) builder.description(description);
                JsonNode items = node.path("items");
                if (items.isObject()) {
                    builder.items(toElement(items, depth + 1));
                } else {
                    builder.items(JsonStringSchema.builder().build());
                }
                yield builder.build();
            }
            case "integer" -> {
                JsonIntegerSchema.Builder builder = JsonIntegerSchema.builder();
                if (description != null) builder.description(description);
                yield builder.build();
            }
            case "number" -> {
                JsonNumberSchema.Builder builder = JsonNumberSchema.builder();
                if (description != null) builder.description(description);
                yield builder.build();
            }
            case "boolean" -> {
                JsonBooleanSchema.Builder builder = JsonBooleanSchema.builder();
                if (description != null) builder.description(description);
                yield builder.build();
            }
            case "string" -> {
                JsonStringSchema.Builder builder = JsonStringSchema.builder();
                if (description != null) builder.description(description);
                yield builder.build();
            }
            default -> throw BusinessException.badRequest("INVALID_TOOL_SCHEMA",
                    "不支持的参数类型：" + type + "（仅支持 string/integer/number/boolean/array/object）");
        };
    }

    /** 校验并规范化参数 Schema 文本，返回紧凑 JSON。 */
    public static String validateSchema(String schemaJson) {
        JsonNode root = parseObject(schemaJson, "参数 Schema");
        toObjectSchema(root, 0);
        return root.toString();
    }

    private static JsonNode parseObject(String json, String label) {
        if (json == null || json.isBlank()) {
            throw BusinessException.badRequest("INVALID_TOOL_SCHEMA", label + "不能为空");
        }
        try {
            JsonNode node = MAPPER.readTree(json);
            if (node == null || !node.isObject()) {
                throw BusinessException.badRequest("INVALID_TOOL_SCHEMA", label + "必须是 JSON 对象");
            }
            return node;
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw BusinessException.badRequest("INVALID_TOOL_SCHEMA", label + "不是合法 JSON：" + e.getMessage());
        }
    }
}
