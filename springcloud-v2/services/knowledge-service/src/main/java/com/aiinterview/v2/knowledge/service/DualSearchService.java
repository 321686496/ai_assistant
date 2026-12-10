package com.aiinterview.v2.knowledge.service;

import com.aiinterview.v2.knowledge.dto.SearchView;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 双知识库检索：用户私有文档（RAG）+ 全局 LLM Wiki，按相似度归并输出。
 * 每个库各取 top-k，再按分数排序截断到 top-k。
 */
@Service
public class DualSearchService {

    private final KnowledgeService knowledgeService;
    private final WikiService wikiService;
    private final int wikiTopK;

    public DualSearchService(KnowledgeService knowledgeService, WikiService wikiService,
                             @Value("${ai.knowledge.wiki-top-k:4}") int wikiTopK) {
        this.knowledgeService = knowledgeService;
        this.wikiService = wikiService;
        this.wikiTopK = wikiTopK;
    }

    public SearchView search(String userId, String query, Integer topK) {
        SearchView docs = knowledgeService.search(userId, query, topK);
        SearchView wiki = wikiService.search(query, wikiTopK);
        List<SearchView.Hit> merged = new ArrayList<>();
        if (docs != null && docs.hits() != null) {
            merged.addAll(docs.hits());
        }
        if (wiki != null && wiki.hits() != null) {
            merged.addAll(wiki.hits());
        }
        merged.sort(Comparator.comparingDouble(SearchView.Hit::score).reversed());
        int limit = Math.max(1, Math.min(topK == null ? 4 : topK, 12));
        List<SearchView.Hit> hits = merged.stream().limit(limit).toList();
        String mode = ("vector".equals(docs == null ? "" : docs.mode())
                || "vector".equals(wiki == null ? "" : wiki.mode())) ? "vector" : "keyword";
        return new SearchView(query, mode, hits);
    }
}
