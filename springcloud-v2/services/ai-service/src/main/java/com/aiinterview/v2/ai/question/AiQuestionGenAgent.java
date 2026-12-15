package com.aiinterview.v2.ai.question;

import com.aiinterview.v2.ai.service.AiGateway;
import com.aiinterview.v2.ai.service.JsonExtract;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;

/**
 * AI 生题 Agent：JD 分析 + 简历 profile + 数量/类型 → 题组 JSON。
 * 输出形状见计划③ Produces 第 6 节；失败返回 {generated:false, code, error} 由 Controller 转
 * ApiResponse.failure（HTTP 200 不抛 5xx）；无模型密钥或调用失败一律降级。
 */
@Service
public class AiQuestionGenAgent {

    private static final Logger log = LoggerFactory.getLogger(AiQuestionGenAgent.class);
    private static final String SYSTEM_PROMPT = loadPrompt("/skills/question-generation.md");
    private static final Set<String> VALID_TYPES =
            Set.of("CONCEPT", "CODING", "SYSTEM_DESIGN", "PROJECT", "BEHAVIOR");
    private static final Set<String> VALID_DIFFICULTIES = Set.of("EASY", "MEDIUM", "HARD");
    static final int DEFAULT_COUNT = 5;
    static final int MAX_COUNT = 10;
    static final int TITLE_FALLBACK_LENGTH = 60;

    private final AiGateway gateway;
    private final ObjectMapper mapper = new ObjectMapper();

    public AiQuestionGenAgent(AiGateway gateway) {
        this.gateway = gateway;
    }

    public JsonNode generate(String userId, String requestId, JsonNode positionAnalysis,
                             JsonNode resumeProfile, Integer count, List<String> types) {
        int limit = count == null || count <= 0 ? DEFAULT_COUNT : Math.min(count, MAX_COUNT);
        try {
            String content = gateway.chat(SYSTEM_PROMPT,
                    buildUserMessage(positionAnalysis, resumeProfile, limit, types), true, 2400, 0.4, null);
            String json = JsonExtract.extract(content);
            if (json == null) {
                return failure("AI_PARSE_FAILED", "模型未返回有效 JSON");
            }
            JsonNode raw = mapper.readTree(json);
            ArrayNode questions = normalize(raw.path("questions"), limit);
            if (questions.isEmpty()) {
                return failure("AI_EMPTY_RESULT", "模型未产出有效题目");
            }
            ObjectNode ok = mapper.createObjectNode();
            ok.put("generated", true);
            ok.set("questions", questions);
            return ok;
        } catch (AiGateway.AiUnavailableException e) {
            log.warn("AI 生题不可用 userId={}: {}", userId, e.getMessage());
            return failure("AI_UNAVAILABLE", e.getMessage());
        } catch (Exception e) {
            log.warn("AI 生题失败 userId={} requestId={}: {}", userId, requestId, e.getMessage());
            return failure("AI_GENERATION_FAILED", "题目生成失败，可稍后重试");
        }
    }

    /** 归一化：type/difficulty 非法宽容归一、title 缺失取 content 前缀、content 缺失丢题、截断到 limit。 */
    ArrayNode normalize(JsonNode rawQuestions, int limit) {
        ArrayNode result = mapper.createArrayNode();
        if (!rawQuestions.isArray()) {
            return result;
        }
        for (JsonNode item : rawQuestions) {
            if (result.size() >= limit) {
                break;
            }
            if (item == null || !item.isObject()) {
                continue;
            }
            String content = item.path("content").asText("");
            if (content.isBlank()) {
                continue;
            }
            String title = item.path("title").asText("");
            if (title.isBlank()) {
                title = content.length() > TITLE_FALLBACK_LENGTH
                        ? content.substring(0, TITLE_FALLBACK_LENGTH) : content;
            }
            ObjectNode question = mapper.createObjectNode();
            question.put("title", title.trim());
            question.put("content", content);
            question.put("type", normalizeEnum(item.path("type").asText(""), VALID_TYPES, "CONCEPT"));
            question.put("difficulty", normalizeEnum(item.path("difficulty").asText(""), VALID_DIFFICULTIES, "MEDIUM"));
            ArrayNode tags = question.putArray("tags");
            if (item.path("tags").isArray()) {
                item.path("tags").forEach(tag -> {
                    if (tag.isTextual() && !tag.asText().isBlank()) {
                        tags.add(tag.asText().trim());
                    }
                });
            }
            question.put("referenceAnswer", item.path("referenceAnswer").asText(""));
            result.add(question);
        }
        return result;
    }

    private String normalizeEnum(String value, Set<String> valid, String fallback) {
        String upper = value == null ? "" : value.trim().toUpperCase();
        return valid.contains(upper) ? upper : fallback;
    }

    private String buildUserMessage(JsonNode positionAnalysis, JsonNode resumeProfile, int count, List<String> types) {
        StringBuilder user = new StringBuilder();
        user.append("请生成 ").append(count).append(" 道题目。");
        if (types != null && !types.isEmpty()) {
            user.append("期望题型：").append(String.join("/", types)).append("。");
        }
        if (positionAnalysis != null && !positionAnalysis.isNull() && positionAnalysis.isObject()) {
            user.append("\n目标职位 JD 分析：\n").append(positionAnalysis.toString());
        }
        if (resumeProfile != null && !resumeProfile.isNull() && resumeProfile.isObject()) {
            user.append("\n候选人简历档案：\n").append(resumeProfile.toString());
        }
        if ((positionAnalysis == null || positionAnalysis.isNull()) && (resumeProfile == null || resumeProfile.isNull())) {
            user.append("\n未提供职位与简历信息，请按常见求职方向出题。");
        }
        return user.toString();
    }

    static ObjectNode failure(String code, String message) {
        ObjectMapper nodeMapper = new ObjectMapper();
        ObjectNode node = nodeMapper.createObjectNode();
        node.put("generated", false);
        node.put("code", code);
        node.put("error", message);
        return node;
    }

    private static String loadPrompt(String location) {
        try (InputStream in = AiQuestionGenAgent.class.getResourceAsStream(location)) {
            if (in == null) {
                throw new IllegalStateException("缺少提示词文件：" + location);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalStateException("读取提示词失败：" + location, e);
        }
    }
}
