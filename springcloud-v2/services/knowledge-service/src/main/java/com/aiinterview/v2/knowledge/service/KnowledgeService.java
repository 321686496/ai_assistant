package com.aiinterview.v2.knowledge.service;

import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.knowledge.dto.DocumentView;
import com.aiinterview.v2.knowledge.dto.SearchView;
import com.aiinterview.v2.knowledge.entity.KnowledgeChunk;
import com.aiinterview.v2.knowledge.entity.KnowledgeDocument;
import com.aiinterview.v2.knowledge.messaging.KnowledgeIndexPublisher;
import com.aiinterview.v2.knowledge.messaging.KnowledgeJob;
import com.aiinterview.v2.knowledge.repository.KnowledgeChunkRepository;
import com.aiinterview.v2.knowledge.repository.KnowledgeDocumentRepository;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.store.embedding.EmbeddingMatch;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * 知识库主流程：上传解析 → 切片 → Qdrant 向量索引（可异步）→ 向量检索；
 * 向量不可用时回退 PG 关键词检索。
 */
@Service
public class KnowledgeService {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeService.class);
    private static final int MAX_CONTENT_CHARS = 800;

    private final KnowledgeDocumentRepository documents;
    private final KnowledgeChunkRepository chunks;
    private final DocumentParser parser;
    private final TextChunker chunker;
    private final EmbeddingService embeddingService;
    private final VectorStore vectorStore;
    private final ObjectProvider<KnowledgeIndexPublisher> publisherProvider;
    private final boolean mqEnabled;
    private final int chunkSize;
    private final int chunkOverlap;
    private final int defaultTopK;
    private final double minScore;
    private final int maxChunksPerDoc;
    private final String retrievalMode;

    public KnowledgeService(KnowledgeDocumentRepository documents, KnowledgeChunkRepository chunks,
                            DocumentParser parser, TextChunker chunker, EmbeddingService embeddingService,
                            VectorStore vectorStore,
                            ObjectProvider<KnowledgeIndexPublisher> publisherProvider,
                            @Value("${ai.mq.enabled:false}") boolean mqEnabled,
                            @Value("${ai.knowledge.chunk-size:500}") int chunkSize,
                            @Value("${ai.knowledge.chunk-overlap:80}") int chunkOverlap,
                            @Value("${ai.knowledge.top-k:4}") int defaultTopK,
                            @Value("${ai.knowledge.min-score:0.12}") double minScore,
                            @Value("${ai.knowledge.max-chunks-per-doc:400}") int maxChunksPerDoc,
                            @Value("${ai.knowledge.retrieval-mode:auto}") String retrievalMode) {
        this.documents = documents;
        this.chunks = chunks;
        this.parser = parser;
        this.chunker = chunker;
        this.embeddingService = embeddingService;
        this.vectorStore = vectorStore;
        this.publisherProvider = publisherProvider;
        this.mqEnabled = mqEnabled;
        this.chunkSize = chunkSize;
        this.chunkOverlap = chunkOverlap;
        this.defaultTopK = defaultTopK;
        this.minScore = minScore;
        this.maxChunksPerDoc = maxChunksPerDoc;
        this.retrievalMode = retrievalMode == null ? "auto" : retrievalMode.toLowerCase(Locale.ROOT);
    }

    public DocumentView upload(String userId, MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw BusinessException.badRequest("EMPTY_FILE", "请选择要上传的文件");
        }
        String filename = safeFilename(file.getOriginalFilename());
        String type = DocumentParser.fileType(filename);
        if (!DocumentParser.supported(type)) {
            throw BusinessException.badRequest("UNSUPPORTED_TYPE", "仅支持 txt、md、pdf、docx 文件");
        }
        KnowledgeDocument document = KnowledgeDocument.processing(UUID.randomUUID().toString(), userId,
                filename, type, file.getSize(), KnowledgeDocument.SCOPE_PERSONAL);
        documents.save(document);
        try {
            String text = parser.extract(filename, file.getBytes());
            if (text == null || text.isBlank()) {
                throw BusinessException.badRequest("EMPTY_CONTENT", "文档没有可解析的文本内容");
            }
            List<TextChunker.Chunk> pieces = chunker.chunk(text, chunkSize, chunkOverlap);
            if (pieces.isEmpty()) {
                throw BusinessException.badRequest("EMPTY_CONTENT", "文档没有可索引的段落");
            }
            if (pieces.size() > maxChunksPerDoc) {
                pieces = pieces.subList(0, maxChunksPerDoc);
            }
            List<KnowledgeChunk> entities = new ArrayList<>(pieces.size());
            for (int i = 0; i < pieces.size(); i++) {
                entities.add(new KnowledgeChunk(document.getId(), i, pieces.get(i).content(),
                        pieces.get(i).heading()));
            }
            chunks.saveAll(entities);
            document.indexed(entities.size());
            documents.save(document);
            scheduleIndex(document);
            return DocumentView.of(document);
        } catch (BusinessException e) {
            document.failed(e.getMessage());
            documents.save(document);
            throw e;
        } catch (Exception e) {
            log.warn("文档解析失败 filename={}: {}", filename, e.getMessage());
            document.failed("文档解析失败：" + e.getMessage());
            documents.save(document);
            throw BusinessException.badRequest("PARSE_FAILED", "文档解析失败，请确认文件格式完整");
        }
    }

    public List<DocumentView> list(String userId) {
        return DocumentView.of(documents.findByUserIdOrderByCreatedAtDesc(userId));
    }

    @Transactional
    public void delete(String userId, String documentId) {
        KnowledgeDocument document = documents.findByIdAndUserId(documentId, userId)
                .orElseThrow(() -> BusinessException.notFound("DOCUMENT_NOT_FOUND", "文档不存在"));
        chunks.deleteByDocumentId(document.getId());
        documents.delete(document);
        vectorStore.removeDoc(document.getId());
    }

    public int reindex(String userId) {
        List<KnowledgeDocument> list = documents.findByUserIdOrderByCreatedAtDesc(userId);
        for (KnowledgeDocument document : list) {
            document.indexed(document.getChunkCount());
            documents.save(document);
            scheduleIndex(document);
        }
        return list.size();
    }

    // ---------- 全局知识库（管理员维护，全员可检索） ----------

    public DocumentView uploadGlobal(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw BusinessException.badRequest("EMPTY_FILE", "请选择要上传的文件");
        }
        if (file.getSize() > 20L * 1024 * 1024) {
            throw BusinessException.badRequest("FILE_TOO_LARGE", "文件大小不能超过 20MB");
        }
        String filename = safeFilename(file.getOriginalFilename());
        String type = DocumentParser.fileType(filename);
        if (!DocumentParser.supported(type)) {
            throw BusinessException.badRequest("UNSUPPORTED_TYPE", "仅支持 txt、md、pdf、docx 文件");
        }
        // 全局文档 user_id 存空串，scope=GLOBAL
        KnowledgeDocument document = KnowledgeDocument.processing(UUID.randomUUID().toString(), "",
                filename, type, file.getSize(), KnowledgeDocument.SCOPE_GLOBAL);
        documents.save(document);
        try {
            String text = parser.extract(filename, file.getBytes());
            if (text == null || text.isBlank()) {
                throw BusinessException.badRequest("EMPTY_CONTENT", "文档没有可解析的文本内容");
            }
            List<TextChunker.Chunk> pieces = chunker.chunk(text, chunkSize, chunkOverlap);
            if (pieces.isEmpty()) {
                throw BusinessException.badRequest("EMPTY_CONTENT", "文档没有可索引的段落");
            }
            if (pieces.size() > maxChunksPerDoc) {
                pieces = pieces.subList(0, maxChunksPerDoc);
            }
            List<KnowledgeChunk> entities = new ArrayList<>(pieces.size());
            for (int i = 0; i < pieces.size(); i++) {
                entities.add(new KnowledgeChunk(document.getId(), i, pieces.get(i).content(),
                        pieces.get(i).heading()));
            }
            chunks.saveAll(entities);
            document.indexed(entities.size());
            documents.save(document);
            scheduleIndex(document);
            return DocumentView.of(document);
        } catch (BusinessException e) {
            document.failed(e.getMessage());
            documents.save(document);
            throw e;
        } catch (Exception e) {
            log.warn("全局文档解析失败 filename={}: {}", filename, e.getMessage());
            document.failed("文档解析失败：" + e.getMessage());
            documents.save(document);
            throw BusinessException.badRequest("PARSE_FAILED", "文档解析失败，请确认文件格式完整");
        }
    }

    public List<DocumentView> listGlobal() {
        return DocumentView.of(documents.findByScopeOrderByCreatedAtDesc(KnowledgeDocument.SCOPE_GLOBAL));
    }

    @Transactional
    public void deleteGlobal(String documentId) {
        KnowledgeDocument document = documents.findById(documentId)
                .filter(doc -> KnowledgeDocument.SCOPE_GLOBAL.equals(doc.getScope()))
                .orElseThrow(() -> BusinessException.notFound("DOCUMENT_NOT_FOUND", "全局文档不存在"));
        chunks.deleteByDocumentId(document.getId());
        documents.delete(document);
        vectorStore.removeDoc(document.getId());
    }

    public KnowledgeDocument findGlobal(String documentId) {
        return documents.findById(documentId)
                .filter(doc -> KnowledgeDocument.SCOPE_GLOBAL.equals(doc.getScope()))
                .orElseThrow(() -> BusinessException.notFound("DOCUMENT_NOT_FOUND", "全局文档不存在"));
    }

    public void reindexOne(String documentId) {
        KnowledgeDocument document = documents.findById(documentId).orElse(null);
        if (document == null) {
            return;
        }
        document.indexed(document.getChunkCount());
        documents.save(document);
        scheduleIndex(document);
    }

    /**
     * 内部文本抽取（career-service 简历解析复用）：与上传解析同源，但不落库、不索引。
     */
    public ExtractView extractInternal(String filename, String contentBase64) {
        if (filename == null || filename.isBlank()) {
            throw BusinessException.badRequest("EMPTY_FILENAME", "文件名不能为空");
        }
        if (contentBase64 == null || contentBase64.isBlank()) {
            throw BusinessException.badRequest("EMPTY_CONTENT", "文件内容不能为空");
        }
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(contentBase64);
        } catch (IllegalArgumentException e) {
            throw BusinessException.badRequest("INVALID_BASE64", "文件内容不是合法的 base64");
        }
        String type = DocumentParser.fileType(filename);
        if (!DocumentParser.supported(type)) {
            throw BusinessException.badRequest("UNSUPPORTED_TYPE", "仅支持 txt、md、pdf、docx 文件");
        }
        String text;
        try {
            text = parser.extract(filename, bytes);
        } catch (Exception e) {
            log.warn("内部文本抽取失败 filename={}: {}", filename, e.getMessage());
            throw BusinessException.badRequest("PARSE_FAILED", "文档解析失败，请确认文件格式完整");
        }
        if (text == null || text.isBlank()) {
            throw BusinessException.badRequest("EMPTY_CONTENT", "文档没有可解析的文本内容");
        }
        return new ExtractView(type, text);
    }

    public record ExtractView(String fileType, String text) {
    }

    /**
     * 双检索入口：Qdrant 向量命中优先，不可用回退 PG 关键词。
     */
    public SearchView search(String userId, String query, Integer topK) {
        int limit = Math.max(1, Math.min(topK == null ? defaultTopK : topK, 12));
        if (query == null || query.isBlank()) {
            return new SearchView(query, retrievalMode, List.of());
        }
        if (vectorStore.available()) {
            float[] queryVector = embeddingService.embedOne(query);
            if (queryVector != null) {
                List<EmbeddingMatch<TextSegment>> matches = vectorStore.searchDocs(queryVector, userId, limit);
                List<SearchView.Hit> hits = new ArrayList<>();
                for (EmbeddingMatch<TextSegment> match : matches) {
                    double score = match.score();
                    if (score < minScore) {
                        continue;
                    }
                    hits.add(docHit(match, score));
                }
                if (!hits.isEmpty()) {
                    return new SearchView(query, "vector", hits);
                }
            }
        }
        return keywordSearch(userId, query, limit);
    }

    private SearchView keywordSearch(String userId, String query, int limit) {
        // 个人语料 + 全局语料合并
        List<KnowledgeChunk> corpus = new ArrayList<>(chunks.findByUserOrGlobal(userId));
        if (corpus.isEmpty()) {
            return new SearchView(query, retrievalMode, List.of());
        }
        Map<String, KnowledgeDocument> documentMap = new HashMap<>();
        for (KnowledgeDocument document : documents.findVisible(userId)) {
            documentMap.put(document.getId(), document);
        }
        List<Scored> scored = new ArrayList<>();
        for (KnowledgeChunk chunk : corpus) {
            double score = KeywordScorer.score(query, chunk.getHeadingPath(), chunk.getContent());
            if (score >= minScore) {
                scored.add(new Scored(chunk, score));
            }
        }
        scored.sort(Comparator.comparingDouble(Scored::score).reversed());
        List<SearchView.Hit> hits = scored.stream().limit(limit).map(item -> {
            KnowledgeDocument document = documentMap.get(item.chunk().getDocumentId());
            String name = document == null ? "未知文档" : document.getFilename();
            String content = item.chunk().getContent();
            if (content.length() > MAX_CONTENT_CHARS) {
                content = content.substring(0, MAX_CONTENT_CHARS) + "…";
            }
            return new SearchView.Hit(item.chunk().getDocumentId(), name, item.chunk().getHeadingPath(),
                    content, Math.round(item.score() * 1000) / 1000.0, "doc");
        }).toList();
        return new SearchView(query, "keyword", hits);
    }

    private SearchView.Hit docHit(EmbeddingMatch<TextSegment> match, double score) {
        TextSegment segment = match.embedded();
        Map<String, Object> meta = segment == null ? Map.of() : segment.metadata().toMap();
        String documentId = String.valueOf(meta.getOrDefault("document_id", ""));
        String filename = String.valueOf(meta.getOrDefault("filename", "未知文档"));
        String heading = String.valueOf(meta.getOrDefault("heading_path", ""));
        String content = segment == null ? "" : segment.text();
        if (content.length() > MAX_CONTENT_CHARS) {
            content = content.substring(0, MAX_CONTENT_CHARS) + "…";
        }
        return new SearchView.Hit(documentId, filename, heading, content,
                Math.round(score * 1000) / 1000.0, "doc");
    }

    /**
     * 由消费者或同步路径调用：本地向量化并写入 Qdrant；失败保留关键词检索能力。
     */
    public void indexDocument(String documentId) {
        KnowledgeDocument document = documents.findById(documentId).orElse(null);
        if (document == null) {
            return;
        }
        List<KnowledgeChunk> list = chunks.findByDocumentIdOrderByChunkIndex(documentId);
        if (list.isEmpty()) {
            document.failed("文档没有可索引内容");
            documents.save(document);
            return;
        }
        try {
            List<String> texts = list.stream()
                    .map(chunk -> chunk.getHeadingPath().isBlank()
                            ? chunk.getContent()
                            : chunk.getHeadingPath() + "\n" + chunk.getContent())
                    .toList();
            if (vectorStore.available()) {
                List<float[]> vectors = embeddingService.embed(texts);
                if (vectors.size() == list.size()) {
                    vectorStore.indexDocChunks(documentId, document.getUserId(), document.getFilename(),
                            document.getScope(),
                            list.stream().map(KnowledgeChunk::getId).toList(),
                            list.stream().map(KnowledgeChunk::getContent).toList(),
                            list.stream().map(KnowledgeChunk::getHeadingPath).toList(),
                            vectors);
                } else {
                    log.warn("向量维度/数量不匹配，文档以关键词模式就绪 documentId={}", documentId);
                }
            }
            document.ready(list.size());
            documents.save(document);
        } catch (Exception e) {
            log.warn("索引失败 documentId={}: {}", documentId, e.getMessage());
            document.failed("索引失败：" + e.getMessage());
            documents.save(document);
        }
    }

    public Map<String, Object> mode() {
        Map<String, Object> view = new HashMap<>();
        view.put("mode", retrievalMode);
        view.put("embedding_model", embeddingService.model());
        view.put("embedding_enabled", embeddingService.enabled());
        view.put("vector_store", vectorStore.available() ? "qdrant" : "disabled");
        view.put("chunk_size", chunkSize);
        view.put("chunk_overlap", chunkOverlap);
        view.put("top_k", defaultTopK);
        view.put("mq_enabled", mqEnabled);
        return view;
    }

    public Map<String, Object> stats() {
        Map<String, Object> view = new HashMap<>();
        view.put("documents", documents.count());
        view.put("chunks", chunks.count());
        view.put("ready", documents.countByStatus(KnowledgeDocument.READY));
        view.put("indexing", documents.countByStatus(KnowledgeDocument.INDEXING));
        view.put("failed", documents.countByStatus(KnowledgeDocument.FAILED));
        return view;
    }

    private void scheduleIndex(KnowledgeDocument document) {
        KnowledgeIndexPublisher publisher = publisherProvider.getIfAvailable();
        if (mqEnabled && publisher != null) {
            try {
                publisher.publish(new KnowledgeJob(document.getId()));
                return;
            } catch (Exception e) {
                log.warn("知识库队列不可用，回退同步索引 documentId={}: {}", document.getId(), e.getMessage());
            }
        }
        indexDocument(document.getId());
    }

    private static String safeFilename(String original) {
        String name = original == null || original.isBlank() ? "document.txt" : original;
        try {
            name = Paths.get(name).getFileName().toString();
        } catch (Exception ignored) {
            // 非法路径时退回原始文件名
        }
        return name.length() <= 255 ? name : name.substring(name.length() - 255);
    }

    private record Scored(KnowledgeChunk chunk, double score) {
    }
}
