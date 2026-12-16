package com.aiinterview.v2.report.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 报告增强段（jdHits/sources）的纯函数集合：
 * JD 要求点提取（计划② analysisJson §2.2）、命中分析提示词组装、模型输出规整、
 * 题目来源格式化（interview metadata 透传）、合并进主评估 JSON。
 * 字段名是计划⑤ report 页渲染合同（Task 4 契约守护测试锁定）；任何一步失败由调用方吞掉后缺省。
 */
public final class JdEnhancement {

    public static final String JD_HITS_FIELD = "jdHits";
    public static final String SOURCES_FIELD = "sources";

    private static final int MAX_HITS = 12;
    private static final int MAX_TEXT_CHARS = 200;

    private JdEnhancement() {
    }

    /** 从 JD 分析提取要求点列表："text（priority）"，priority 缺失只取 text；空 text 剔除。 */
    public static List<String> extractRequirements(JsonNode analysis) {
        List<String> requirements = new ArrayList<>();
        if (analysis == null || analysis.isNull() || !analysis.isObject()) {
            return requirements;
        }
        for (JsonNode item : analysis.path("requirements")) {
            if (!item.isObject()) {
                continue;
            }
            String text = item.path("text").asText("").trim();
            if (text.isEmpty()) {
                continue;
            }
            String priority = item.path("priority").asText("").trim();
            requirements.add(truncate(priority.isEmpty() ? text : text + "（" + priority + "）"));
        }
        return requirements;
    }

    /** 命中分析 user 提示词：要求点逐条编号 + 整场转写。 */
    public static String buildHitsUserPrompt(List<String> requirements, String transcript) {
        StringBuilder builder = new StringBuilder("【JD 要求点】（逐条判断命中情况）：\n");
        for (int i = 0; i < requirements.size(); i++) {
            builder.append(i + 1).append(". ").append(requirements.get(i)).append('\n');
        }
        builder.append("\n【整场转写】：\n")
                .append(transcript == null || transcript.isBlank() ? "（无）" : transcript)
                .append("\n\n请输出命中分析 JSON。");
        return builder.toString();
    }

    /**
     * 规整模型输出为合同形状：requirement 非空才保留；hit 取显式布尔否则按 score>=60 判定；
     * score clamp 到 0-100（显式 hit 时缺省 60、否则 0）；空 comment 归一为空串；最多 MAX_HITS 条。
     */
    public static JsonNode normalizeHits(ObjectMapper mapper, JsonNode raw) {
        ArrayNode hits = mapper.createArrayNode();
        if (raw == null || raw.isNull() || !raw.isObject()) {
            return hits;
        }
        for (JsonNode item : raw.path("jd_hits")) {
            if (!item.isObject()) {
                continue;
            }
            String requirement = truncate(item.path("requirement").asText("").trim());
            if (requirement.isEmpty()) {
                continue;
            }
            boolean declaredHit = item.path("hit").asBoolean(false);
            int score = Math.max(0, Math.min(100, item.path("score").asInt(declaredHit ? 60 : 0)));
            boolean hit = item.path("hit").isBoolean() ? declaredHit : score >= 60;
            ObjectNode normalized = mapper.createObjectNode();
            normalized.put("requirement", requirement);
            normalized.put("hit", hit);
            normalized.put("score", score);
            normalized.put("comment", truncate(item.path("comment").asText("").trim()));
            hits.add(normalized);
            if (hits.size() >= MAX_HITS) {
                break;
            }
        }
        return hits;
    }

    /** metadata sources → 报告展示文案数组：取 detail（缺省用 type）去重；入参 null 返回空。 */
    public static List<String> formatSources(List<Map<String, Object>> metadataSources) {
        List<String> labels = new ArrayList<>();
        if (metadataSources == null) {
            return labels;
        }
        for (Map<String, Object> item : metadataSources) {
            if (item == null) {
                continue;
            }
            String detail = String.valueOf(item.getOrDefault("detail", "")).trim();
            String type = String.valueOf(item.getOrDefault("type", "")).trim();
            String label = detail.isEmpty() ? type : detail;
            if (!label.isEmpty() && !labels.contains(label)) {
                labels.add(label);
            }
        }
        return labels;
    }

    /** 合并增强段：data 非 ObjectNode（模型输出非对象）静默跳过；空段不写键。 */
    public static void mergeEnhancement(ObjectMapper mapper, JsonNode data, JsonNode jdHits, List<String> sources) {
        if (!(data instanceof ObjectNode target)) {
            return;
        }
        if (jdHits != null && jdHits.isArray() && !jdHits.isEmpty()) {
            target.set(JD_HITS_FIELD, jdHits);
        }
        if (sources != null && !sources.isEmpty()) {
            ArrayNode nodes = mapper.createArrayNode();
            sources.forEach(nodes::add);
            target.set(SOURCES_FIELD, nodes);
        }
    }

    static String truncate(String value) {
        if (value == null) {
            return "";
        }
        return value.length() <= MAX_TEXT_CHARS ? value : value.substring(0, MAX_TEXT_CHARS);
    }
}
