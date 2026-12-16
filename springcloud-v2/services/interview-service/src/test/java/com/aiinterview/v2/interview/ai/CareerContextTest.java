package com.aiinterview.v2.interview.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** JD 上下文提取与合并的纯函数合同（Produces 第 5 节）。 */
class CareerContextTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void 提取要求点技术栈与考察点() throws Exception {
        var analysis = mapper.readTree("""
                {"requirements":[{"text":"熟悉分布式事务","priority":"必须"},{"text":"英语读写","priority":"加分"}],
                 "techStack":["Java","Redis"],"focusPoints":["高并发场景设计"]}
                """);
        String context = CareerContext.build(analysis);
        assertThat(context)
                .contains("【职位要求】").contains("1. 熟悉分布式事务（必须）").contains("2. 英语读写（加分）")
                .contains("【技术栈】Java、Redis")
                .contains("【考察点】高并发场景设计");
    }

    @Test
    void 优先级缺失时只取要求文本() throws Exception {
        var analysis = mapper.readTree("{\"requirements\":[{\"text\":\"熟悉 JVM\"}]}");
        assertThat(CareerContext.build(analysis)).contains("1. 熟悉 JVM").doesNotContain("（");
    }

    @Test
    void 空节点或缺失键返回空串() {
        assertThat(CareerContext.build(null)).isEmpty();
        assertThat(CareerContext.build(mapper.createObjectNode())).isEmpty();
    }

    @Test
    void 输出截断至1600字符() throws Exception {
        StringBuilder longText = new StringBuilder();
        for (int i = 0; i < 200; i++) {
            longText.append("这是一个非常长的要求点内容").append(i).append("；");
        }
        var analysis = mapper.readTree("{\"requirements\":[{\"text\":\"" + longText + "\"}]}");
        assertThat(CareerContext.build(analysis).length()).isLessThanOrEqualTo(1600);
    }

    @Test
    void 合并时空注入段保持RAG不变() {
        assertThat(CareerContext.combine("", "RAG上下文")).isEqualTo("RAG上下文");
        assertThat(CareerContext.combine(null, "RAG上下文")).isEqualTo("RAG上下文");
        assertThat(CareerContext.combine("【职位要求】x", "RAG上下文"))
                .isEqualTo("【职位要求】x\n\nRAG上下文");
    }
}
