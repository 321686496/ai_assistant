package com.aiinterview.v2.report.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * reportJson 增强段契约守护（计划⑤ report 页渲染合同——最终版本）：
 * 字段名/元素键/sources 元素类型/提示词输出键一旦漂移，此测试立即失败。
 */
class ReportEnhancementContractTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void 增强段字段名锁定() {
        assertThat(JdEnhancement.JD_HITS_FIELD).isEqualTo("jdHits");
        assertThat(JdEnhancement.SOURCES_FIELD).isEqualTo("sources");
    }

    @Test
    void 增强段JSON形状符合计划五渲染合同() throws Exception {
        var hits = JdEnhancement.normalizeHits(mapper, mapper.readTree(
                "{\"jd_hits\":[{\"requirement\":\"熟悉分布式事务\",\"hit\":true,\"score\":80,\"comment\":\"[01:00] 提到\"}]}"));
        var data = mapper.createObjectNode();
        JdEnhancement.mergeEnhancement(mapper, data, hits,
                JdEnhancement.formatSources(List.of(Map.of("type", "BANK", "detail", "场景「Java 基础」推送 3 题"))));
        List<String> hitKeys = new ArrayList<>();
        data.at("/jdHits/0").fieldNames().forEachRemaining(hitKeys::add);
        assertThat(hitKeys).containsExactlyInAnyOrder("requirement", "hit", "score", "comment");
        assertThat(data.at("/jdHits/0/hit").isBoolean()).isTrue();
        assertThat(data.at("/jdHits/0/score").isInt()).isTrue();
        assertThat(data.at("/sources/0").isTextual()).isTrue();
    }

    @Test
    void 命中分析提示词锁定输出键() {
        assertThat(ReportService.JD_HITS_SYSTEM)
                .contains("\"jd_hits\"")
                .contains("\"requirement\"")
                .contains("\"hit\"")
                .contains("\"score\"")
                .contains("\"comment\"");
    }
}
