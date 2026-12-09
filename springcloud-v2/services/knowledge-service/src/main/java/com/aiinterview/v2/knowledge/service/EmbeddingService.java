package com.aiinterview.v2.knowledge.service;

import com.aiinterview.v2.knowledge.client.AiClient;
import feign.FeignException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * 向量化网关：未配置模型密钥或调用失败时返回空列表，由检索层回退关键词模式。
 */
@Service
public class EmbeddingService {

    private static final Logger log = LoggerFactory.getLogger(EmbeddingService.class);
    private static final int BATCH = 32;

    private final AiClient aiClient;
    private final String embeddingModel;

    public EmbeddingService(AiClient aiClient, @Value("${ai.knowledge.embedding-model:text-embedding-3-small}") String embeddingModel) {
        this.aiClient = aiClient;
        this.embeddingModel = embeddingModel;
    }

    public List<List<Double>> embed(List<String> texts) {
        if (texts == null || texts.isEmpty()) {
            return List.of();
        }
        List<List<Double>> vectors = new ArrayList<>(texts.size());
        for (int start = 0; start < texts.size(); start += BATCH) {
            List<String> batch = texts.subList(start, Math.min(texts.size(), start + BATCH));
            List<List<Double>> part = embedBatch(batch);
            if (part.size() != batch.size()) {
                log.debug("向量批量结果数量不一致，回退关键词检索");
                return List.of();
            }
            vectors.addAll(part);
        }
        return vectors;
    }

    private List<List<Double>> embedBatch(List<String> batch) {
        try {
            var response = aiClient.embed(new AiClient.EmbedCommand(batch));
            if (response == null || !response.success() || response.data() == null
                    || response.data().vectors() == null) {
                return List.of();
            }
            return response.data().vectors();
        } catch (FeignException e) {
            log.debug("向量化失败 status={}，回退关键词检索", e.status());
            return List.of();
        } catch (Exception e) {
            log.debug("向量化异常，回退关键词检索: {}", e.getMessage());
            return List.of();
        }
    }

    public String model() {
        return embeddingModel;
    }
}
