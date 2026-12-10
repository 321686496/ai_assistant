package com.aiinterview.v2.knowledge.service;

import com.aiinterview.v2.knowledge.client.AiClient;
import com.aiinterview.v2.knowledge.config.AiGroupConfigProvider;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.openai.OpenAiEmbeddingModel;
import dev.langchain4j.model.output.Response;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 向量化网关：优先本地 LangChain4j EmbeddingModel，不可用时回退 ai-service Feign，
 * 都失败则返回空列表，由检索层回退关键词模式。
 */
@Service
public class EmbeddingService {

    private static final Logger log = LoggerFactory.getLogger(EmbeddingService.class);
    private static final int BATCH = 32;

    private final AiGroupConfigProvider configProvider;
    private final AiClient aiClient;
    /** 按配置指纹缓存模型实例，配置组切换后自动重建 */
    private final ConcurrentHashMap<String, EmbeddingModel> models = new ConcurrentHashMap<>();

    public EmbeddingService(AiGroupConfigProvider configProvider, AiClient aiClient) {
        this.configProvider = configProvider;
        this.aiClient = aiClient;
    }

    public boolean enabled() {
        return configProvider.current().enabled();
    }

    public String model() {
        return configProvider.current().embeddingModel();
    }

    private EmbeddingModel localModel() {
        AiGroupConfigProvider.GroupConfig config = configProvider.current();
        if (!config.enabled()) {
            return null;
        }
        String trimmed = config.baseUrl().trim();
        // root 需为 effectively final 才能被 lambda 引用
        final String root = trimmed.endsWith("/") ? trimmed.substring(0, trimmed.length() - 1) : trimmed;
        String fingerprint = root + "|" + config.apiKey() + "|" + config.embeddingModel();
        return models.computeIfAbsent(fingerprint, ignored -> OpenAiEmbeddingModel.builder()
                .baseUrl(root)
                .apiKey(config.apiKey())
                .modelName(config.embeddingModel())
                .timeout(Duration.ofSeconds(60))
                .build());
    }

    /**
     * 批量向量化；不可用或失败返回空列表（调用方回退关键词）。
     */
    public List<float[]> embed(List<String> texts) {
        if (texts == null || texts.isEmpty()) {
            return List.of();
        }
        EmbeddingModel model = localModel();
        if (model != null) {
            try {
                List<float[]> vectors = new ArrayList<>(texts.size());
                for (int start = 0; start < texts.size(); start += BATCH) {
                    List<String> batch = texts.subList(start, Math.min(texts.size(), start + BATCH));
                    Response<List<Embedding>> response = model.embedAll(
                            batch.stream().map(TextSegment::from).toList());
                    List<Embedding> embeddings = response == null ? null : response.content();
                    if (embeddings == null || embeddings.size() != batch.size()) {
                        log.debug("本地向量批量结果数量不一致，尝试 Feign 回退");
                        return embedViaFeign(texts);
                    }
                    for (Embedding embedding : embeddings) {
                        vectors.add(embedding.vector());
                    }
                }
                return vectors;
            } catch (Exception e) {
                log.debug("本地向量化失败，尝试 Feign 回退: {}", e.getMessage());
                return embedViaFeign(texts);
            }
        }
        return embedViaFeign(texts);
    }

    /**
     * 单条向量化；不可用返回 null。
     */
    public float[] embedOne(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        List<float[]> vectors = embed(List.of(text));
        return vectors.isEmpty() ? null : vectors.get(0);
    }

    private List<float[]> embedViaFeign(List<String> texts) {
        try {
            var response = aiClient.embed(new AiClient.EmbedCommand(texts));
            if (response == null || !response.success() || response.data() == null
                    || response.data().vectors() == null || response.data().vectors().size() != texts.size()) {
                return List.of();
            }
            List<float[]> vectors = new ArrayList<>(texts.size());
            for (List<Double> vector : response.data().vectors()) {
                float[] values = new float[vector.size()];
                for (int i = 0; i < vector.size(); i++) {
                    values[i] = vector.get(i).floatValue();
                }
                vectors.add(values);
            }
            return vectors;
        } catch (Exception e) {
            log.debug("Feign 向量化失败 status={}，回退关键词检索", e.getMessage());
            return List.of();
        }
    }
}
