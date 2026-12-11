package com.aiinterview.v2.knowledge.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * LLM Wiki 入库整理器：把上传文件的原始文本交给 LLM 深度理解，
 * 重写成规范化的 markdown 知识条目（标题/分类/关键词/摘要/正文）。
 */
@Service
public class WikiOrganizer {

    private static final Logger log = LoggerFactory.getLogger(WikiOrganizer.class);
    private static final int MAX_SOURCE_CHARS = 12000;
    private static final String SYSTEM = """
            你是知识库编辑。把给定的原始文档内容深度理解后，整理成一条规范化知识条目。
            只输出 JSON，不要解释，字段如下：
            - title: 条目标题（10字以内，名词短语）
            - category: 分类（如 算法/工程/系统设计/AI/数据库/网络 等，一个词）
            - keywords: 关键词数组（3-8个，用于索引检索匹配）
            - summary: 一句话摘要（30字以内，说明这条知识回答什么问题）
            - content: markdown 正文（结构化重写：## 小节、要点列表、保留原文的关键数据与结论；
              剔除广告、页眉页脚、重复内容；不超过 3000 字；面向 AI 检索阅读，概念准确、条理清晰）
            忠于原文事实，不要编造原文没有的内容。""";

    private final WikiChatClient chatClient;
    private final ObjectMapper mapper = new ObjectMapper();

    public WikiOrganizer(WikiChatClient chatClient) {
        this.chatClient = chatClient;
    }

    public boolean available() {
        return chatClient.available();
    }

    /**
     * AI 整理；未配置模型或调用失败时返回 null，由调用方回退"原文直存"。
     */
    public Organized organize(String rawText) {
        if (!chatClient.available() || rawText == null || rawText.isBlank()) {
            return null;
        }
        String source = rawText.length() > MAX_SOURCE_CHARS
                ? rawText.substring(0, MAX_SOURCE_CHARS) + "\n…（超长截断）"
                : rawText;
        try {
            String text = chatClient.chat(SYSTEM, "文档内容：\n" + source);
            if (text == null) {
                return null;
            }
            JsonNode node = mapper.readTree(JsonExtract.extract(text));
            String content = node.path("content").asText("");
            String title = node.path("title").asText("");
            if (content.isBlank() || title.isBlank()) {
                return null;
            }
            return new Organized(title, node.path("category").asText("综合"),
                    String.join(",", iterableOf(node.path("keywords"))),
                    node.path("summary").asText(""), content);
        } catch (Exception e) {
            log.warn("LLM Wiki 整理失败，回退原文直存: {}", e.getMessage());
            return null;
        }
    }

    private static List<String> iterableOf(JsonNode array) {
        if (!array.isArray()) {
            return List.of();
        }
        List<String> values = new ArrayList<>();
        for (JsonNode item : array) {
            String value = item.asText("").trim();
            if (!value.isEmpty()) {
                values.add(value);
            }
        }
        return values;
    }

    public record Organized(String title, String category, String keywords, String summary, String content) {
    }
}
