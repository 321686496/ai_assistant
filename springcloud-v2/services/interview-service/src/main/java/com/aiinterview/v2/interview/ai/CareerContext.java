package com.aiinterview.v2.interview.ai;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * 面试中 AI 参考回答的职位 JD 上下文（spec 第 4 节"模拟面试出题增强"）。
 * 纯函数：从 JD 分析 JSON（计划② Produces §2.2）提取要求点/技术栈/考察点摘要。
 * 简历 profile 摘要暂不注入（CareerApplicationStatusPayload 未携带 resumeId，见"范围边界"第 2 条）。
 */
public final class CareerContext {

    private static final int MAX_CHARS = 1600;

    private CareerContext() {
    }

    /** 提取 JD 摘要；analysis 为 null 或无有效内容时返回空串（不注入）。 */
    public static String build(JsonNode analysis) {
        if (analysis == null || !analysis.isObject()) {
            return "";
        }
        StringBuilder context = new StringBuilder();
        appendRequirements(context, analysis.path("requirements"));
        appendList(context, "【技术栈】", analysis.path("techStack"));
        appendList(context, "【考察点】", analysis.path("focusPoints"));
        String result = context.toString().trim();
        return result.length() > MAX_CHARS ? result.substring(0, MAX_CHARS) : result;
    }

    /** 合并 JD 段与 RAG 段；JD 段为空时保持 RAG 原样（旧行为）。 */
    public static String combine(String careerContext, String ragContext) {
        if (careerContext == null || careerContext.isBlank()) {
            return ragContext == null ? "" : ragContext;
        }
        return careerContext + "\n\n" + (ragContext == null ? "" : ragContext);
    }

    private static void appendRequirements(StringBuilder context, JsonNode requirements) {
        if (!requirements.isArray() || requirements.isEmpty()) {
            return;
        }
        StringBuilder line = new StringBuilder("【职位要求】");
        int index = 1;
        for (JsonNode requirement : requirements) {
            String text = requirement.path("text").asText("").trim();
            if (text.isEmpty()) {
                continue;
            }
            String priority = requirement.path("priority").asText("").trim();
            line.append("\n").append(index++).append(". ").append(text);
            if (!priority.isEmpty()) {
                line.append("（").append(priority).append("）");
            }
        }
        if (index > 1) {
            context.append(line).append("\n");
        }
    }

    private static void appendList(StringBuilder context, String title, JsonNode items) {
        if (!items.isArray() || items.isEmpty()) {
            return;
        }
        StringBuilder line = new StringBuilder(title);
        boolean first = true;
        for (JsonNode item : items) {
            String text = item.asText("").trim();
            if (text.isEmpty()) {
                continue;
            }
            line.append(first ? "" : "、").append(text);
            first = false;
        }
        if (!first) {
            context.append(line).append("\n");
        }
    }
}
