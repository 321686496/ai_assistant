package com.aiinterview.v2.knowledge.config;

import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.store.embedding.qdrant.QdrantEmbeddingStore;
import io.qdrant.client.QdrantClient;
import io.qdrant.client.QdrantGrpcClient;
import io.qdrant.client.grpc.Collections.Distance;
import io.qdrant.client.grpc.Collections.VectorParams;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.concurrent.TimeUnit;

/**
 * LangChain4j + Qdrant 装配：
 * - EmbeddingModel：由 EmbeddingService 按 AI 配置组动态构建（见 AiGroupConfigProvider），此处不再静态装配；
 * - QdrantClient / 两个集合的 EmbeddingStore（interview_docs 用户文档、llm_wiki 全局知识）。
 */
@Configuration
public class VectorStoreConfig {

    private static final Logger log = LoggerFactory.getLogger(VectorStoreConfig.class);

    @Bean(destroyMethod = "shutdownNow")
    @ConditionalOnProperty(name = "ai.vector.enabled", havingValue = "true")
    public ManagedChannel qdrantChannel(
            @Value("${ai.vector.host:localhost}") String host,
            @Value("${ai.vector.port:6334}") int port) {
        return ManagedChannelBuilder.forAddress(host, port)
                .usePlaintext()
                .maxInboundMessageSize(32 * 1024 * 1024)
                .keepAliveTime(30, TimeUnit.SECONDS)
                .build();
    }

    @Bean(destroyMethod = "close")
    @ConditionalOnProperty(name = "ai.vector.enabled", havingValue = "true")
    public QdrantClient qdrantClient(ManagedChannel qdrantChannel) {
        return new QdrantClient(QdrantGrpcClient.newBuilder(qdrantChannel).build());
    }

    @Bean
    @ConditionalOnProperty(name = "ai.vector.enabled", havingValue = "true")
    public QdrantEmbeddingStore docsEmbeddingStore(
            QdrantClient qdrantClient,
            @Value("${ai.vector.docs-collection:interview_docs}") String collection,
            @Value("${ai.knowledge.embed-dim:1536}") int dim) {
        logCollectionDim(collection, dim);
        ensureCollection(qdrantClient, collection, dim);
        return QdrantEmbeddingStore.builder()
                .client(qdrantClient)
                .collectionName(collection)
                .build();
    }

    @Bean
    @ConditionalOnProperty(name = "ai.vector.enabled", havingValue = "true")
    public QdrantEmbeddingStore wikiEmbeddingStore(
            QdrantClient qdrantClient,
            @Value("${ai.vector.wiki-collection:llm_wiki}") String collection,
            @Value("${ai.knowledge.embed-dim:1536}") int dim) {
        logCollectionDim(collection, dim);
        ensureCollection(qdrantClient, collection, dim);
        return QdrantEmbeddingStore.builder()
                .client(qdrantClient)
                .collectionName(collection)
                .build();
    }

    /**
     * 启动时校验并打印集合维度：dim 仍取启动配置 ai.knowledge.embed-dim，
     * 集合维度在启动时固定，AI 配置组切换为不同维度模型时需删除并重建集合。
     */
    private void logCollectionDim(String collection, int dim) {
        if (dim <= 0) {
            log.warn("Qdrant 集合 {} 配置维度非法 dim={}，请检查 ai.knowledge.embed-dim", collection, dim);
            return;
        }
        log.info("Qdrant 集合 {} 启动固定维度 dim={}（切换不同维度模型需重建集合）", collection, dim);
    }

    // 集合维度在启动时固定为配置的 dim，此处不做动态调整；
    // 若 AI 配置组切换为不同维度的 embedding 模型，需删除并重建集合。
    private void ensureCollection(QdrantClient client, String collection, int dim) {
        try {
            Boolean exists = client.collectionExistsAsync(collection).get();
            if (!Boolean.TRUE.equals(exists)) {
                client.createCollectionAsync(collection, VectorParams.newBuilder()
                        .setDistance(Distance.Cosine)
                        .setSize(dim)
                        .build()).get();
                log.info("已创建 Qdrant 集合 {} (dim={})", collection, dim);
            }
        } catch (Exception e) {
            throw new IllegalStateException("Qdrant 集合初始化失败: " + collection + " - " + e.getMessage(), e);
        }
    }
}
