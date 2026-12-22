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
import java.util.Set;

/**
 * 作答批改 Agent：题目 + 用户答案 + 参考答案 → aiFeedbackJson（评分/参考答案对照/改进建议）。
 * 输出形状见计划③ Produces 第 6 节；失败返回 {generated:false, code, error} 由 Controller 转
 * ApiResponse.failure（HTTP 200 不抛 5xx）；空作答直接 EMPTY_INPUT 不调模型。
 */
@Service
public class AnswerFeedbackAgent {

    private static final Logger log = LoggerFactory.getLogger(AnswerFeedbackAgent.class);
    private static final String SYSTEM_PROMPT = loadPrompt("/skills/answer-feedback.md");
    private static final Set<String> VALID_VERDICTS = Set.of("GOOD", "PARTIAL", "POOR");

    private final AiGateway gateway;
    private final ObjectMapper mapper = new ObjectMapper();

    public AnswerFeedbackAgent(AiGateway gateway) {
        this.gateway = gateway;
    }

    public JsonNode feedback(String userId, String recordId, JsonNode question,
                             String questionType, String userAnswer, String referenceAnswer) {
        if (userAnswer == null || userAnswer.isBlank()) {
            return failure("EMPTY_INPUT", "用户作答不能为空");
        }
        try {
            // 推理模型（如 glm-5.3-flash）思考过程会占用大量输出 token，且批改需输出 7 个字段
            // （含逐点对照 Markdown 与 keyPoints），1200 容易截断导致 JSON 大括号不闭合。留足预算。
            String content = gateway.chat(SYSTEM_PROMPT,
                    buildUserMessage(question, questionType, userAnswer, referenceAnswer), true, 3000, 0.3, null);
            String json = JsonExtract.extract(content);
            if (json == null) {
                return failure("AI_PARSE_FAILED", "模型未返回有效 JSON");
            }
            JsonNode raw = mapper.readTree(json);
            ObjectNode ok = mapper.createObjectNode();
            ok.put("generated", true);
            ok.set("feedback", normalizeFeedback(raw));
            return ok;
        } catch (AiGateway.AiUnavailableException e) {
            log.warn("AI 批改不可用 userId={}: {}", userId, e.getMessage());
            return failure("AI_UNAVAILABLE", e.getMessage());
        } catch (Exception e) {
            log.warn("AI 批改失败 userId={} recordId={}: {}", userId, recordId, e.getMessage());
            return failure("AI_GENERATION_FAILED", "作答批改失败，可稍后重试");
        }
    }

    /** 归一化：score clamp 0~100、verdict 非法 → PARTIAL、数组缺失 → []、文本缺失 → ""。 */
    ObjectNode normalizeFeedback(JsonNode raw) {
        ObjectNode feedback = mapper.createObjectNode();
        int score = raw.path("feedback").path("score").isNumber()
                ? raw.path("feedback").path("score").asInt()
                : raw.path("score").isNumber() ? raw.path("score").asInt() : 0;
        feedback.put("score", Math.max(0, Math.min(100, score)));
        String verdict = raw.path("feedback").path("verdict").asText(raw.path("verdict").asText(""));
        feedback.put("verdict", normalizeEnum(verdict, VALID_VERDICTS, "PARTIAL"));
        JsonNode source = raw.has("feedback") && raw.path("feedback").isObject() ? raw.path("feedback") : raw;
        feedback.set("strengths", stringArray(source.path("strengths")));
        feedback.set("gaps", stringArray(source.path("gaps")));
        feedback.put("referenceComparison", source.path("referenceComparison").asText(""));
        feedback.set("suggestions", stringArray(source.path("suggestions")));
        feedback.set("keyPoints", stringArray(source.path("keyPoints")));
        return feedback;
    }

    private String normalizeEnum(String value, Set<String> valid, String fallback) {
        String upper = value == null ? "" : value.trim().toUpperCase();
        return valid.contains(upper) ? upper : fallback;
    }

    private ArrayNode stringArray(JsonNode node) {
        ArrayNode array = mapper.createArrayNode();
        if (node.isArray()) {
            node.forEach(item -> {
                if (item.isTextual() && !item.asText().isBlank()) {
                    array.add(item.asText());
                }
            });
        }
        return array;
    }

    private String buildUserMessage(JsonNode question, String questionType, String userAnswer, String referenceAnswer) {
        StringBuilder user = new StringBuilder();
        user.append("题目类型：").append(questionType == null || questionType.isBlank() ? "未知" : questionType).append("\n");
        user.append("题目：\n").append(question == null || question.isNull() ? "（未提供题面）" : question.toString()).append("\n");
        user.append("候选人作答：\n").append(userAnswer).append("\n");
        if (referenceAnswer != null && !referenceAnswer.isBlank()) {
            user.append("参考答案：\n").append(referenceAnswer);
        } else {
            user.append("（未提供参考答案，请按题意自拟要点后对照）");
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
        try (InputStream in = AnswerFeedbackAgent.class.getResourceAsStream(location)) {
            if (in == null) {
                throw new IllegalStateException("缺少提示词文件：" + location);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalStateException("读取提示词失败：" + location, e);
        }
    }
}
