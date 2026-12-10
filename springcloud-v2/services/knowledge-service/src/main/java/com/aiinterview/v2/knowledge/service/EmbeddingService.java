package com.aiinterview.v2.knowledge.service;

import com.aiinterview.v2.knowledge.client.AiClient;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.output.Response;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * 向量化网关：优先本地 LangChain4j EmbeddingModel，不可用时回退 ai-service Feign，
 * 都失败则返回空列表，由检索层回退关键词模式。
 */
@Service
public class EmbeddingService {

    private static final Logger log = LoggerFactory.getLogger(EmbeddingService.class);
    private static final int BATCH = 32;

    private final ObjectProvider<EmbeddingModel> localModel;
    private final AiClient aiClient;
    private final String embeddingModel;

    public EmbeddingService(ObjectProvider<EmbeddingModel> localModel, AiClient aiClient,
                            @Value("${ai.knowledge.embedding-model:text-embedding-3-small}") String embeddingModel) {
        this.localModel = localModel;
        this.aiClient = aiClient;
        this.embeddingModel = embeddingModel;
    }

    public boolean enabled() {
        return localModel.getIfAvailable() != null;
    }

    public String model() {
        return embeddingModel;
    }

    /**
     * 批量向量化；不可用或失败返回空列表（调用方回退关键词）。
     */
    public List<float[]> embed(List<String> texts) {
        if (texts == null || texts.isEmpty()) {
            return List.of();
        }
        EmbeddingModel model = localModel.getIfAvailable();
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
