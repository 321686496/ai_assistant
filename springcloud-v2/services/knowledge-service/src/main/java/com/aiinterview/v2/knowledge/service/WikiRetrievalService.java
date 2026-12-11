package com.aiinterview.v2.knowledge.service;

import com.aiinterview.v2.knowledge.dto.SearchView;
import com.aiinterview.v2.knowledge.entity.WikiEntry;
import com.aiinterview.v2.knowledge.repository.WikiEntryRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.StringJoiner;

/**
 * LLM Wiki 检索（标准模式）：
 * 1. 构建 index 索引清单（每条：id / 标题 / 分类 / 关键词 / 摘要）；
 * 2. 用户提问 → LLM 读索引，挑出相关条目 id；
 * 3. 读取选中条目的 md 全文返回，由上层回答模型整理后响应。
 * 未配置 AI 密钥时降级为关键词匹配。
 */
@Service
public class WikiRetrievalService {

    private static final Logger log = LoggerFactory.getLogger(WikiRetrievalService.class);
    private static final int MAX_CONTENT_CHARS = 2500;
    private static final String SELECT_SYSTEM = """
            你是知识库检索器。下面是一份知识库索引清单，每行一个条目：
            id | 标题 | 分类 | 关键词 | 摘要
            根据用户问题，选出能帮助回答该问题的条目，最多 %d 条，按相关性从高到低排序。
            只输出 JSON，不要解释：{"ids": ["条目id", ...]}
            没有相关条目时输出 {"ids": []}。""";

    private final WikiEntryRepository entries;
    private final WikiChatClient chatClient;
    private final ObjectMapper mapper = new ObjectMapper();
    private final int defaultTopK;
    private final double minScore;

    public WikiRetrievalService(WikiEntryRepository entries, WikiChatClient chatClient,
                                @Value("${ai.knowledge.top-k:4}") int defaultTopK,
                                @Value("${ai.knowledge.min-score:0.12}") double minScore) {
        this.entries = entries;
        this.chatClient = chatClient;
        this.defaultTopK = defaultTopK;
        this.minScore = minScore;
    }

    public boolean aiAvailable() {
        return chatClient.available();
    }

    /**
     * index 索引文件内容（markdown），LLM 检索的输入，也可导出人工查看。
     */
    public String indexMarkdown() {
        StringJoiner index = new StringJoiner("\n");
        for (WikiEntry entry : entries.findAllByOrderByUpdatedAtDesc()) {
            if (!WikiEntry.READY.equals(entry.getStatus())) {
                continue;
            }
            String summary = entry.getSummary().isBlank() ? truncate(entry.getContent(), 60) : entry.getSummary();
            index.add(String.format("- %s | %s | %s | %s | %s",
                    entry.getId(), entry.getTitle(),
                    entry.getCategory().isBlank() ? "未分类" : entry.getCategory(),
                    entry.getKeywords().isBlank() ? entry.getTags() : entry.getKeywords(),
                    summary.replace('\n', ' ')));
        }
        return index.length() == 0 ? "（索引为空）" : index.toString();
    }

    public SearchView retrieve(String query, Integer topK) {
        int limit = Math.max(1, Math.min(topK == null ? defaultTopK : topK, 8));
        if (query == null || query.isBlank()) {
            return new SearchView(query, "wiki_index", List.of());
        }
        if (aiAvailable()) {
            List<WikiEntry> selected = selectByLlm(query, limit);
            if (!selected.isEmpty()) {
                List<SearchView.Hit> hits = new ArrayList<>();
                for (WikiEntry entry : selected) {
                    hits.add(toHit(entry, 1.0 - hits.size() * 0.01));
                }
                return new SearchView(query, "wiki_index", hits);
            }
        }
        return keywordSearch(query, limit);
    }

    /**
     * LLM 读索引 → 挑条目 id → 读取 md 全文。
     */
    private List<WikiEntry> selectByLlm(String query, int limit) {
        try {
            String text = chatClient.chat(SELECT_SYSTEM.formatted(limit),
                    "知识库索引：\n" + indexMarkdown() + "\n\n用户问题：" + query);
            if (text == null) {
                return List.of();
            }
            JsonNode node = mapper.readTree(JsonExtract.extract(text));
            JsonNode ids = node.path("ids");
            if (!ids.isArray()) {
                return List.of();
            }
            List<WikiEntry> selected = new ArrayList<>();
            for (JsonNode id : ids) {
                if (selected.size() >= limit) {
                    break;
                }
                entries.findById(id.asText()).filter(entry -> WikiEntry.READY.equals(entry.getStatus()))
                        .ifPresent(selected::add);
            }
            return selected;
        } catch (Exception e) {
            log.warn("LLM 索引检索失败，回退关键词: {}", e.getMessage());
            return List.of();
        }
    }

    private SearchView keywordSearch(String query, int limit) {
        record Scored(WikiEntry entry, double score) {
        }
        List<Scored> scored = new ArrayList<>();
        for (WikiEntry entry : entries.findAllByOrderByUpdatedAtDesc()) {
            if (!WikiEntry.READY.equals(entry.getStatus())) {
                continue;
            }
            double score = KeywordScorer.score(query,
                    entry.getTitle() + " " + entry.getCategory() + " " + entry.getKeywords() + " " + entry.getTags(),
                    entry.getContent());
            if (score >= minScore) {
                scored.add(new Scored(entry, score));
            }
        }
        scored.sort(Comparator.comparingDouble(Scored::score).reversed());
        List<SearchView.Hit> hits = scored.stream().limit(limit)
                .map(item -> toHit(item.entry(), Math.round(item.score() * 1000) / 1000.0))
                .toList();
        return new SearchView(query, "keyword", hits);
    }

    private SearchView.Hit toHit(WikiEntry entry, double score) {
        String content = entry.getContent();
        if (content.length() > MAX_CONTENT_CHARS) {
            content = content.substring(0, MAX_CONTENT_CHARS) + "\n…（超长截断）";
        }
        String heading = entry.getCategory().isBlank() ? entry.getTags() : entry.getCategory();
        return new SearchView.Hit(entry.getId(), entry.getTitle(), heading, content, score, "wiki");
    }

    private static String truncate(String text, int max) {
        if (text == null) {
            return "";
        }
        return text.length() <= max ? text : text.substring(0, max) + "…";
    }
}
