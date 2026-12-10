package com.aiinterview.v2.knowledge.config;

import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.openai.OpenAiEmbeddingModel;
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
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;
import java.util.concurrent.TimeUnit;

/**
 * LangChain4j + Qdrant 装配：
 * - EmbeddingModel：配置了 AI 密钥时直连 OpenAI 兼容网关；
 * - QdrantClient / 两个集合的 EmbeddingStore（interview_docs 用户文档、llm_wiki 全局知识）。
 */
@Configuration
public class VectorStoreConfig {

    private static final Logger log = LoggerFactory.getLogger(VectorStoreConfig.class);

    @Bean
    @ConditionalOnExpression("'${ai.knowledge.ai-api-key:}' != ''")
    public EmbeddingModel embeddingModel(
            @Value("${ai.knowledge.ai-base-url:https://api.openai.com/v1}") String baseUrl,
            @Value("${ai.knowledge.ai-api-key:}") String apiKey,
            @Value("${ai.knowledge.embedding-model:text-embedding-3-small}") String model,
            @Value("${ai.knowledge.embed-timeout-seconds:60}") long timeoutSeconds) {
        String root = baseUrl.trim();
        if (root.endsWith("/")) {
            root = root.substring(0, root.length() - 1);
        }
        return OpenAiEmbeddingModel.builder()
                .baseUrl(root)
                .apiKey(apiKey)
                .modelName(model)
                .timeout(Duration.ofSeconds(timeoutSeconds))
                .build();
    }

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
        ensureCollection(qdrantClient, collection, dim);
        return QdrantEmbeddingStore.builder()
                .client(qdrantClient)
                .collectionName(collection)
                .build();
    }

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
