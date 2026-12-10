package com.aiinterview.v2.knowledge.service;

import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.knowledge.dto.SearchView;
import com.aiinterview.v2.knowledge.dto.WikiEntryView;
import com.aiinterview.v2.knowledge.entity.WikiChunk;
import com.aiinterview.v2.knowledge.entity.WikiEntry;
import com.aiinterview.v2.knowledge.repository.WikiChunkRepository;
import com.aiinterview.v2.knowledge.repository.WikiEntryRepository;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.store.embedding.EmbeddingMatch;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * LLM Wiki 知识库：全局共享的 LLM/AI 知识条目，管理员维护，
 * 与用户私有文档（RAG）构成双知识库。向量存 Qdrant llm_wiki 集合。
 */
@Service
public class WikiService {

    private static final Logger log = LoggerFactory.getLogger(WikiService.class);
    private static final int MAX_CONTENT_CHARS = 800;

    private final WikiEntryRepository entries;
    private final WikiChunkRepository chunks;
    private final TextChunker chunker;
    private final EmbeddingService embeddingService;
    private final VectorStore vectorStore;
    private final int chunkSize;
    private final int chunkOverlap;
    private final int defaultTopK;
    private final double minScore;

    public WikiService(WikiEntryRepository entries, WikiChunkRepository chunks, TextChunker chunker,
                       EmbeddingService embeddingService, VectorStore vectorStore,
                       @Value("${ai.knowledge.chunk-size:500}") int chunkSize,
                       @Value("${ai.knowledge.chunk-overlap:80}") int chunkOverlap,
                       @Value("${ai.knowledge.top-k:4}") int defaultTopK,
                       @Value("${ai.knowledge.min-score:0.12}") double minScore) {
        this.entries = entries;
        this.chunks = chunks;
        this.chunker = chunker;
        this.embeddingService = embeddingService;
        this.vectorStore = vectorStore;
        this.chunkSize = chunkSize;
        this.chunkOverlap = chunkOverlap;
        this.defaultTopK = defaultTopK;
        this.minScore = minScore;
    }

    // ---------- 管理端 ----------

    public WikiEntryView create(String title, String category, String tags, String content) {
        validate(title, content);
        WikiEntry entry = WikiEntry.processing(UUID.randomUUID().toString(), title.trim(),
                category == null ? "" : category.trim(), tags == null ? "" : tags.trim(), content);
        entries.save(entry);
        indexEntry(entry);
        return WikiEntryView.of(entries.findById(entry.getId()).orElse(entry));
    }

    public WikiEntryView update(String id, String title, String category, String tags, String content) {
        validate(title, content);
        WikiEntry entry = entries.findById(id)
                .orElseThrow(() -> BusinessException.notFound("WIKI_NOT_FOUND", "Wiki 条目不存在"));
        entry.apply(title.trim(), category, tags, content);
        entries.save(entry);
        indexEntry(entry);
        return WikiEntryView.of(entries.findById(entry.getId()).orElse(entry));
    }

    @Transactional
    public void delete(String id) {
        WikiEntry entry = entries.findById(id)
                .orElseThrow(() -> BusinessException.notFound("WIKI_NOT_FOUND", "Wiki 条目不存在"));
        chunks.deleteByEntryId(entry.getId());
        entries.delete(entry);
        vectorStore.removeWiki(entry.getId());
    }

    /**
     * 全量重建向量索引。
     */
    public int reindexAll() {
        List<WikiEntry> list = entries.findAllByOrderByUpdatedAtDesc();
        int count = 0;
        for (WikiEntry entry : list) {
            entry.indexed(entry.getChunkCount());
            entries.save(entry);
            indexEntry(entry);
            count++;
        }
        return count;
    }

    // ---------- 查询端 ----------

    public List<WikiEntryView> list(String category) {
        List<WikiEntry> list = category == null || category.isBlank()
                ? entries.findAllByOrderByUpdatedAtDesc()
                : entries.findByCategoryOrderByUpdatedAtDesc(category.trim());
        return WikiEntryView.of(list);
    }

    public WikiEntryView get(String id) {
        return WikiEntryView.of(entries.findById(id)
                .orElseThrow(() -> BusinessException.notFound("WIKI_NOT_FOUND", "Wiki 条目不存在")));
    }

    /**
     * Wiki 语义检索：Qdrant 全局检索优先，回退 PG 关键词。
     */
    public SearchView search(String query, Integer topK) {
        int limit = Math.max(1, Math.min(topK == null ? defaultTopK : topK, 12));
        if (query == null || query.isBlank()) {
            return new SearchView(query, retrievalMode(), List.of());
        }
        if (vectorStore.available()) {
            float[] queryVector = embeddingService.embedOne(query);
            if (queryVector != null) {
                List<EmbeddingMatch<TextSegment>> matches = vectorStore.searchWiki(queryVector, limit);
                List<SearchView.Hit> hits = new ArrayList<>();
                for (EmbeddingMatch<TextSegment> match : matches) {
                    if (match.score() < minScore) {
                        continue;
                    }
                    hits.add(wikiHit(match, match.score()));
                }
                if (!hits.isEmpty()) {
                    return new SearchView(query, "vector", hits);
                }
            }
        }
        return keywordSearch(query, limit);
    }

    private SearchView keywordSearch(String query, int limit) {
        List<WikiEntry> all = entries.findAllByOrderByUpdatedAtDesc();
        List<Scored> scored = new ArrayList<>();
        for (WikiEntry entry : all) {
            double score = KeywordScorer.score(query, entry.getTitle() + " " + entry.getTags(),
                    entry.getContent());
            if (score >= minScore) {
                scored.add(new Scored(entry, score));
            }
        }
        scored.sort(Comparator.comparingDouble(Scored::score).reversed());
        List<SearchView.Hit> hits = scored.stream().limit(limit).map(item -> {
            WikiEntry entry = item.entry();
            String content = entry.getContent();
            if (content.length() > MAX_CONTENT_CHARS) {
                content = content.substring(0, MAX_CONTENT_CHARS) + "…";
            }
            return new SearchView.Hit(entry.getId(), entry.getTitle(), entry.getCategory(),
                    content, Math.round(item.score() * 1000) / 1000.0, "wiki");
        }).toList();
        return new SearchView(query, "keyword", hits);
    }

    private SearchView.Hit wikiHit(EmbeddingMatch<TextSegment> match, double score) {
        TextSegment segment = match.embedded();
        Map<String, Object> meta = segment == null ? Map.of() : segment.metadata().toMap();
        String entryId = String.valueOf(meta.getOrDefault("wiki_id", ""));
        String title = String.valueOf(meta.getOrDefault("title", "未知条目"));
        String category = String.valueOf(meta.getOrDefault("category", ""));
        String heading = String.valueOf(meta.getOrDefault("heading_path", ""));
        String content = segment == null ? "" : segment.text();
        if (content.length() > MAX_CONTENT_CHARS) {
            content = content.substring(0, MAX_CONTENT_CHARS) + "…";
        }
        return new SearchView.Hit(entryId, title, heading.isEmpty() ? category : heading,
                content, Math.round(score * 1000) / 1000.0, "wiki");
    }

    private String retrievalMode() {
        return vectorStore.available() ? "auto" : "keyword";
    }

    public Map<String, Object> stats() {
        Map<String, Object> view = new HashMap<>();
        view.put("entries", entries.count());
        view.put("ready", entries.countByStatus(WikiEntry.READY));
        view.put("failed", entries.countByStatus(WikiEntry.FAILED));
        return view;
    }

    // ---------- 内部实现 ----------

    /**
     * 切片 → 本地向量化 → 写入 Qdrant llm_wiki；失败落 FAILED，可 reindexAll 重试。
     */
    private void indexEntry(WikiEntry entry) {
        chunks.deleteByEntryId(entry.getId());
        try {
            String text = entry.getTitle() + "\n" + entry.getContent();
            List<TextChunker.Chunk> pieces = chunker.chunk(text, chunkSize, chunkOverlap);
            if (pieces.isEmpty()) {
                entry.failed("条目没有可索引内容");
                entries.save(entry);
                return;
            }
            List<WikiChunk> entities = new ArrayList<>(pieces.size());
            for (int i = 0; i < pieces.size(); i++) {
                entities.add(new WikiChunk(entry.getId(), i, pieces.get(i).content(), pieces.get(i).heading()));
            }
            chunks.saveAll(entities);
            entry.indexed(entities.size());
            if (vectorStore.available()) {
                List<String> texts = entities.stream()
                        .map(chunk -> chunk.getHeadingPath().isBlank()
                                ? chunk.getContent()
                                : chunk.getHeadingPath() + "\n" + chunk.getContent())
                        .toList();
                List<float[]> vectors = embeddingService.embed(texts);
                if (vectors.size() == entities.size()) {
                    vectorStore.indexWikiChunks(entry.getId(), entry.getTitle(), entry.getCategory(),
                            entities.stream().map(WikiChunk::getId).toList(),
                            entities.stream().map(WikiChunk::getContent).toList(),
                            entities.stream().map(WikiChunk::getHeadingPath).toList(),
                            vectors);
                } else {
                    log.warn("Wiki 向量化数量不匹配，条目以关键词模式就绪 wikiId={}", entry.getId());
                }
            }
            entry.ready(entities.size());
            entries.save(entry);
        } catch (Exception e) {
            log.warn("Wiki 索引失败 wikiId={}: {}", entry.getId(), e.getMessage());
            entry.failed("索引失败：" + e.getMessage());
            entries.save(entry);
        }
    }

    private void validate(String title, String content) {
        if (title == null || title.isBlank()) {
            throw BusinessException.badRequest("EMPTY_TITLE", "标题不能为空");
        }
        if (content == null || content.isBlank()) {
            throw BusinessException.badRequest("EMPTY_CONTENT", "内容不能为空");
        }
    }

    private record Scored(WikiEntry entry, double score) {
    }
}
