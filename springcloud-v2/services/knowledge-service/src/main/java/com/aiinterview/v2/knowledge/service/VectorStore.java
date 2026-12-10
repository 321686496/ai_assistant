package com.aiinterview.v2.knowledge.service;

import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.store.embedding.EmbeddingMatch;
import dev.langchain4j.store.embedding.EmbeddingSearchRequest;
import dev.langchain4j.store.embedding.EmbeddingSearchResult;
import dev.langchain4j.store.embedding.filter.Filter;
import dev.langchain4j.store.embedding.qdrant.QdrantEmbeddingStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static dev.langchain4j.store.embedding.filter.MetadataFilterBuilder.metadataKey;

/**
 * Qdrant 向量库封装：用户文档（interview_docs）与全局 LLM Wiki（llm_wiki）两个集合。
 * 未启用 Qdrant 或调用失败时由调用方回退关键词检索。
 */
@Service
public class VectorStore {

    private static final Logger log = LoggerFactory.getLogger(VectorStore.class);

    private final QdrantEmbeddingStore docsStore;
    private final QdrantEmbeddingStore wikiStore;
    private final boolean enabled;

    public VectorStore(@Qualifier("docsEmbeddingStore") ObjectProvider<QdrantEmbeddingStore> docsStore,
                       @Qualifier("wikiEmbeddingStore") ObjectProvider<QdrantEmbeddingStore> wikiStore,
                       @Value("${ai.vector.enabled:false}") boolean enabled) {
        this.docsStore = docsStore.getIfAvailable();
        this.wikiStore = wikiStore.getIfAvailable();
        this.enabled = enabled && this.docsStore != null;
    }

    public boolean available() {
        return enabled;
    }

    /**
     * 文档切片入库：id 使用 PG chunk 主键，便于命中后回查元数据。
     */
    public int indexDocChunks(String documentId, String userId, String filename, String scope,
                              List<Long> chunkIds, List<String> contents, List<String> headings,
                              List<float[]> vectors) {
        if (!enabled || chunkIds.isEmpty()) {
            return 0;
        }
        try {
            List<TextSegment> segments = new ArrayList<>(chunkIds.size());
            List<Embedding> embeddings = new ArrayList<>(chunkIds.size());
            List<String> ids = new ArrayList<>(chunkIds.size());
            for (int i = 0; i < chunkIds.size(); i++) {
                Map<String, Object> meta = new HashMap<>();
                meta.put("user_id", userId);
                meta.put("document_id", documentId);
                meta.put("filename", filename == null ? "" : filename);
                meta.put("scope", scope == null ? "PERSONAL" : scope);
                meta.put("chunk_index", i);
                meta.put("heading_path", headings.get(i) == null ? "" : headings.get(i));
                segments.add(TextSegment.from(contents.get(i), Metadata.from(meta)));
                embeddings.add(new Embedding(vectors.get(i)));
                ids.add(String.valueOf(chunkIds.get(i)));
            }
            docsStore.addAll(ids, embeddings, segments);
            return ids.size();
        } catch (Exception e) {
            throw new IllegalStateException("Qdrant 文档向量写入失败: " + e.getMessage(), e);
        }
    }

    /**
     * Wiki 切片入库：全局共享，无 userId 过滤。
     */
    public int indexWikiChunks(String entryId, String title, String category,
                               List<Long> chunkIds, List<String> contents, List<String> headings,
                               List<float[]> vectors) {
        if (!enabled || wikiStore == null || chunkIds.isEmpty()) {
            return 0;
        }
        try {
            List<TextSegment> segments = new ArrayList<>(chunkIds.size());
            List<Embedding> embeddings = new ArrayList<>(chunkIds.size());
            List<String> ids = new ArrayList<>(chunkIds.size());
            for (int i = 0; i < chunkIds.size(); i++) {
                Map<String, Object> meta = new HashMap<>();
                meta.put("wiki_id", entryId);
                meta.put("title", title == null ? "" : title);
                meta.put("category", category == null ? "" : category);
                meta.put("chunk_index", i);
                meta.put("heading_path", headings.get(i) == null ? "" : headings.get(i));
                segments.add(TextSegment.from(contents.get(i), Metadata.from(meta)));
                embeddings.add(new Embedding(vectors.get(i)));
                ids.add(String.valueOf(chunkIds.get(i)));
            }
            wikiStore.addAll(ids, embeddings, segments);
            return ids.size();
        } catch (Exception e) {
            throw new IllegalStateException("Qdrant Wiki 向量写入失败: " + e.getMessage(), e);
        }
    }

    public List<EmbeddingMatch<TextSegment>> searchDocs(float[] queryVector, String userId, int limit) {
        if (!enabled) {
            return List.of();
        }
        try {
            // 命中个人文档或全局文档（旧数据无 scope 元数据，仍按 user_id 命中）
            Filter filter = metadataKey("user_id").isEqualTo(userId)
                    .or(metadataKey("scope").isEqualTo("GLOBAL"));
            return search(docsStore, queryVector, filter, limit);
        } catch (Exception e) {
            log.warn("Qdrant 文档检索失败，回退关键词: {}", e.getMessage());
            return List.of();
        }
    }

    public List<EmbeddingMatch<TextSegment>> searchWiki(float[] queryVector, int limit) {
        if (!enabled || wikiStore == null) {
            return List.of();
        }
        try {
            return search(wikiStore, queryVector, null, limit);
        } catch (Exception e) {
            log.warn("Qdrant Wiki 检索失败，回退关键词: {}", e.getMessage());
            return List.of();
        }
    }

    public void removeDoc(String documentId) {
        if (!enabled) {
            return;
        }
        try {
            docsStore.removeAll(metadataKey("document_id").isEqualTo(documentId));
        } catch (Exception e) {
            log.warn("Qdrant 删除文档向量失败 documentId={}: {}", documentId, e.getMessage());
        }
    }

    public void removeWiki(String entryId) {
        if (!enabled || wikiStore == null) {
            return;
        }
        try {
            wikiStore.removeAll(metadataKey("wiki_id").isEqualTo(entryId));
        } catch (Exception e) {
            log.warn("Qdrant 删除 Wiki 向量失败 wikiId={}: {}", entryId, e.getMessage());
        }
    }

    private List<EmbeddingMatch<TextSegment>> search(QdrantEmbeddingStore store, float[] queryVector,
                                                     Filter filter, int limit) {
        var builder = EmbeddingSearchRequest.builder()
                .queryEmbedding(new Embedding(queryVector))
                .maxResults(limit);
        if (filter != null) {
            builder.filter(filter);
        }
        EmbeddingSearchResult<TextSegment> result = store.search(builder.build());
        return result == null ? List.of() : result.matches();
    }
}
