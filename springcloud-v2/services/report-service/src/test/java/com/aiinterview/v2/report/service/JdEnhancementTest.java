package com.aiinterview.v2.report.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** JD 命中分析与来源增强段纯函数：提取/规整/格式化/合并的字段名与边界。 */
class JdEnhancementTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void 提取JD要求点并附加优先级() throws Exception {
        JsonNode analysis = mapper.readTree("""
                {"requirements":[{"text":"熟悉分布式事务","priority":"必须"},{"text":"英语流利","priority":"加分"},{"text":"","priority":"必须"},{"text":"无优先级项"}]}
                """);
        assertThat(JdEnhancement.extractRequirements(analysis))
                .containsExactly("熟悉分布式事务（必须）", "英语流利（加分）", "无优先级项");
    }

    @Test
    void 无分析节点时要求点为空() {
        assertThat(JdEnhancement.extractRequirements(null)).isEmpty();
        assertThat(JdEnhancement.extractRequirements(mapper.nullNode())).isEmpty();
        assertThat(JdEnhancement.extractRequirements(mapper.createObjectNode())).isEmpty();
    }

    @Test
    void 规整命中分析输出() throws Exception {
        JsonNode raw = mapper.readTree("""
                {"jd_hits":[
                  {"requirement":"熟悉分布式事务","hit":true,"score":85,"comment":"[03:12] 提到 TCC 实践"},
                  {"requirement":"英语流利","score":40,"comment":"未涉及"},
                  {"requirement":"","score":90,"comment":"空要求点剔除"},
                  {"requirement":"字符串hit按score判定","hit":"yes","score":150,"comment":""},
                  "non_object_item"
                ]}
                """);
        JsonNode hits = JdEnhancement.normalizeHits(mapper, raw);
        assertThat(hits).hasSize(3);
        assertThat(hits.get(0).get("hit").asBoolean()).isTrue();
        assertThat(hits.get(0).get("score").asInt()).isEqualTo(85);
        assertThat(hits.get(1).get("hit").asBoolean()).isFalse();
        assertThat(hits.get(1).get("score").asInt()).isEqualTo(40);
        assertThat(hits.get(2).get("hit").asBoolean()).isTrue();
        assertThat(hits.get(2).get("score").asInt()).isEqualTo(100);
        assertThat(hits.get(2).get("comment").asText()).isEmpty();
    }

    @Test
    void 命中条目超上限截断() throws Exception {
        StringBuilder builder = new StringBuilder("{\"jd_hits\":[");
        for (int i = 0; i < 20; i++) {
            if (i > 0) {
                builder.append(',');
            }
            builder.append("{\"requirement\":\"要求").append(i).append("\",\"hit\":true,\"score\":80}");
        }
        builder.append("]}");
        assertThat(JdEnhancement.normalizeHits(mapper, mapper.readTree(builder.toString()))).hasSize(12);
    }

    @Test
    void 无效输入规整为空数组() {
        assertThat(JdEnhancement.normalizeHits(mapper, null).isEmpty()).isTrue();
        assertThat(JdEnhancement.normalizeHits(mapper, mapper.nullNode()).isEmpty()).isTrue();
        assertThat(JdEnhancement.normalizeHits(mapper, mapper.createObjectNode()).isEmpty()).isTrue();
    }

    @Test
    void 格式化题目来源为展示文案() {
        // List.of 不允许 null 元素，此处需覆盖「列表项为 null 时跳过」的分支，故用 Arrays.asList
        assertThat(JdEnhancement.formatSources(Arrays.asList(
                Map.of("type", "BANK", "count", 3, "detail", "场景「Java 基础」推送 3 题"),
                Map.of("type", "JD_DRIVEN"),
                null,
                Map.of("detail", "场景「Java 基础」推送 3 题"))))
                .containsExactly("场景「Java 基础」推送 3 题", "JD_DRIVEN");
        assertThat(JdEnhancement.formatSources(null)).isEmpty();
    }

    @Test
    void 合并增强段到报告JSON() throws Exception {
        JsonNode data = mapper.readTree("{\"total_score\":80,\"strengths\":[]}");
        JsonNode hits = JdEnhancement.normalizeHits(mapper, mapper.readTree(
                "{\"jd_hits\":[{\"requirement\":\"熟悉分布式事务\",\"hit\":true,\"score\":80,\"comment\":\"[01:00] 提到\"}]}"));
        JdEnhancement.mergeEnhancement(mapper, data, hits, List.of("场景「Java 基础」推送 3 题"));
        assertThat(data.at("/jdHits/0/requirement").asText()).isEqualTo("熟悉分布式事务");
        assertThat(data.at("/sources/0").asText()).isEqualTo("场景「Java 基础」推送 3 题");
        assertThat(data.at("/total_score").asInt()).isEqualTo(80);
    }

    @Test
    void 空增强段与非对象结果不合并() throws Exception {
        JsonNode data = mapper.readTree("{\"total_score\":80}");
        JdEnhancement.mergeEnhancement(mapper, data, mapper.createArrayNode(), List.of());
        assertThat(data.has("jdHits")).isFalse();
        assertThat(data.has("sources")).isFalse();
        JsonNode arrayData = mapper.readTree("[1,2]");
        JdEnhancement.mergeEnhancement(mapper, arrayData, null, List.of("x"));
        assertThat(arrayData.isArray()).isTrue();
    }

    @Test
    void 命中分析提示词包含全部要求点与转写() {
        String prompt = JdEnhancement.buildHitsUserPrompt(List.of("熟悉分布式事务（必须）"), "[01:00][我] ……");
        assertThat(prompt).contains("1. 熟悉分布式事务（必须）").contains("[01:00][我]").contains("命中分析 JSON");
    }

    @Test
    void 超长字段截断到200字符() {
        assertThat(JdEnhancement.truncate("长".repeat(300))).hasSize(200);
    }
}
