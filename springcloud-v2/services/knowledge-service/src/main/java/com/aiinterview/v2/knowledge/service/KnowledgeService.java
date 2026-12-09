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
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * 知识库主流程：上传解析 → 切片 → 向量索引（可异步）→ 检索；向量不可用时回退关键词。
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
    private final ObjectProvider<KnowledgeIndexPublisher> publisherProvider;
    private final ObjectMapper objectMapper;
    private final boolean mqEnabled;
    private final int chunkSize;
    private final int chunkOverlap;
    private final int defaultTopK;
    private final double minScore;
    private final int maxChunksPerDoc;
    private final String retrievalMode;

    public KnowledgeService(KnowledgeDocumentRepository documents, KnowledgeChunkRepository chunks,
                            DocumentParser parser, TextChunker chunker, EmbeddingService embeddingService,
                            ObjectProvider<KnowledgeIndexPublisher> publisherProvider, ObjectMapper objectMapper,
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
        this.publisherProvider = publisherProvider;
        this.objectMapper = objectMapper;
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
                filename, type, file.getSize());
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

    public SearchView search(String userId, String query, Integer topK) {
        int limit = Math.max(1, Math.min(topK == null ? defaultTopK : topK, 12));
        if (query == null || query.isBlank()) {
            return new SearchView(query, retrievalMode, List.of());
        }
        List<KnowledgeChunk> corpus = chunks.findByUserId(userId);
        if (corpus.isEmpty()) {
            return new SearchView(query, retrievalMode, List.of());
        }
        Map<String, KnowledgeDocument> documentMap = new HashMap<>();
        for (KnowledgeDocument document : documents.findByUserIdOrderByCreatedAtDesc(userId)) {
            documentMap.put(document.getId(), document);
        }

        String mode = retrievalMode;
        List<Double> queryVector = List.of();
        if (!"keyword".equals(mode)) {
            List<List<Double>> embedded = embeddingService.embed(List.of(query));
            if (!embedded.isEmpty()) {
                queryVector = embedded.get(0);
            } else {
                mode = "keyword";
            }
        }

        List<Scored> scored = new ArrayList<>();
        if ("vector".equals(mode) && queryVector.isEmpty()) {
            return new SearchView(query, mode, List.of());
        }
        for (KnowledgeChunk chunk : corpus) {
            double score;
            if (!queryVector.isEmpty() && chunk.getDim() > 0 && !chunk.getEmbedding().isBlank()) {
                score = cosine(queryVector, parseVector(chunk.getEmbedding()));
            } else {
                score = KeywordScorer.score(query, chunk.getHeadingPath(), chunk.getContent());
            }
            if (score >= minScore) {
                scored.add(new Scored(chunk, score));
            }
        }
        if (scored.isEmpty() && !"vector".equals(mode)) {
            mode = "keyword";
            for (KnowledgeChunk chunk : corpus) {
                double score = KeywordScorer.score(query, chunk.getHeadingPath(), chunk.getContent());
                if (score > 0) {
                    scored.add(new Scored(chunk, score));
                }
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
                    content, Math.round(item.score() * 1000) / 1000.0);
        }).toList();
        return new SearchView(query, mode, hits);
    }

    /**
     * 由消费者或同步路径调用：批量生成向量并落库，失败保留关键词检索能力。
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
            List<List<Double>> vectors = embeddingService.embed(texts);
            if (vectors.size() == list.size()) {
                for (int i = 0; i < list.size(); i++) {
                    List<Double> vector = vectors.get(i);
                    list.get(i).embed(objectMapper.writeValueAsString(vector), vector.size(),
                            embeddingService.model());
                }
                chunks.saveAll(list);
            } else {
                log.warn("向量维度/数量不匹配，文档以关键词模式就绪 documentId={}", documentId);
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

    private List<Double> parseVector(String json) {
        try {
            Double[] values = objectMapper.readValue(json, Double[].class);
            List<Double> vector = new ArrayList<>(values.length);
            for (Double value : values) {
                vector.add(value == null ? 0 : value);
            }
            return vector;
        } catch (Exception e) {
            return List.of();
        }
    }

    private static double cosine(List<Double> a, List<Double> b) {
        if (a == null || b == null || a.isEmpty() || b.isEmpty() || a.size() != b.size()) {
            return 0;
        }
        double dot = 0;
        double normA = 0;
        double normB = 0;
        for (int i = 0; i < a.size(); i++) {
            double x = a.get(i);
            double y = b.get(i);
            dot += x * y;
            normA += x * x;
            normB += y * y;
        }
        if (normA == 0 || normB == 0) {
            return 0;
        }
        return dot / (Math.sqrt(normA) * Math.sqrt(normB));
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
