package com.aiinterview.v2.interview.service;

import java.util.List;
import java.util.Map;

/**
 * 题目来源 metadata 的结构与文案工厂（spec 第 5 节"模拟面试溯源对齐"）。
 * type 枚举：BANK=场景题库推送（当前唯一实际写入路径）；
 * JD_DRIVEN/RESUME_DRIVEN 预留给出题注入计划（spec 第 4 节，尚未承接），
 * 届时在 recordQuestionSources 处追加来源项即可，metadata JSON 顶层键 sources 不变。
 */
public final class QuestionSources {

    public static final String TYPE_BANK = "BANK";
    public static final String TYPE_JD_DRIVEN = "JD_DRIVEN";
    public static final String TYPE_RESUME_DRIVEN = "RESUME_DRIVEN";

    private QuestionSources() {
    }

    /** 场景题库来源项：detail 即报告页展示文案（reportJson.sources 元素直接采用）。 */
    public static Map<String, Object> bank(String scenarioTitle, int count) {
        String title = scenarioTitle == null || scenarioTitle.isBlank() ? "未命名场景" : scenarioTitle.trim();
        return Map.of("type", TYPE_BANK, "count", count,
                "detail", "场景「" + title + "」推送 " + count + " 题");
    }

    /** metadata 列整体结构：{"sources":[...]}。 */
    public static Map<String, Object> metadata(List<Map<String, Object>> sources) {
        return Map.of("sources", sources);
    }
}
