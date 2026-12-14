package com.aiinterview.v2.knowledge.config;

import com.aiinterview.v2.common.util.CryptoUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * 读取 ai-service 库中启用中的 AI 配置组（60s TTL），
 * knowledge-service 据此动态构建 embedding 模型；读取失败回退本服务环境变量。
 */
@Component
public class AiGroupConfigProvider {

    private static final Logger log = LoggerFactory.getLogger(AiGroupConfigProvider.class);
    private static final long CACHE_TTL_MS = 60_000;

    private final JdbcTemplate jdbcTemplate;
    private final String internalToken;
    private final String envBaseUrl;
    private final String envApiKey;
    private final String envModel;
    private final int envDim;
    private final String wikiModel;
    private volatile GroupConfig cached;
    private volatile long cachedAt;

    public AiGroupConfigProvider(JdbcTemplate jdbcTemplate,
                                 @Value("${ai.security.internal-token:dev-only-secret-change-me-please}") String internalToken,
                                 @Value("${ai.knowledge.ai-base-url:https://api.openai.com/v1}") String envBaseUrl,
                                 @Value("${ai.knowledge.ai-api-key:}") String envApiKey,
                                 @Value("${ai.knowledge.embedding-model:text-embedding-3-small}") String envModel,
                                 @Value("${ai.knowledge.embed-dim:1536}") int envDim,
                                 @Value("${ai.knowledge.chat-model:}") String wikiModel) {
        this.jdbcTemplate = jdbcTemplate;
        this.internalToken = internalToken;
        this.envBaseUrl = envBaseUrl;
        this.envApiKey = envApiKey;
        this.envModel = envModel;
        this.envDim = envDim;
        this.wikiModel = wikiModel;
    }

    public GroupConfig current() {
        long now = System.currentTimeMillis();
        GroupConfig snapshot = cached;
        if (snapshot != null && now - cachedAt < CACHE_TTL_MS) {
            return snapshot;
        }
        synchronized (this) {
            if (cached != null && System.currentTimeMillis() - cachedAt < CACHE_TTL_MS) {
                return cached;
            }
            cached = load();
            cachedAt = System.currentTimeMillis();
            return cached;
        }
    }

    private GroupConfig load() {
        try {
            List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                    """
                    SELECT COALESCE(platforms->'embedding'->>'baseUrl', NULLIF(base_url, '')) AS embedding_url,
                           COALESCE(platforms->'embedding'->>'apiKeyEnc', api_key_enc) AS embedding_key,
                           COALESCE(platforms->'chat'->>'baseUrl', NULLIF(base_url, '')) AS chat_url,
                           COALESCE(platforms->'chat'->>'apiKeyEnc', api_key_enc) AS chat_key,
                           (platforms->'chat' IS NOT NULL) AS independent_chat, embedding_model, chat_model, embed_dim
                    FROM ai.ai_config_group WHERE enabled = TRUE LIMIT 1
                    """);
            if (!rows.isEmpty()) {
                Map<String, Object> row = rows.get(0);
                String apiKey = CryptoUtil.decrypt((String) row.get("embedding_key"), internalToken);
                String chatKey = CryptoUtil.decrypt((String) row.get("chat_key"), internalToken);
                boolean independentChat = Boolean.TRUE.equals(row.get("independent_chat"));
                String model = independentChat || wikiModel.isBlank()
                        ? valueOrDefault(row, "chat_model", "gpt-4o-mini") : wikiModel;
                return new GroupConfig(
                        valueOrDefault(row, "embedding_url", envBaseUrl), apiKey,
                        valueOrDefault(row, "embedding_model", envModel),
                        row.get("embed_dim") instanceof Number number ? number.intValue() : envDim,
                        !apiKey.isBlank(), new ChatConfig(valueOrDefault(row, "chat_url", envBaseUrl), chatKey, model));
            }
        } catch (Exception e) {
            log.debug("读取 AI 配置组失败，回退环境变量: {}", e.getMessage());
        }
        return new GroupConfig(envBaseUrl, envApiKey, envModel, envDim, !envApiKey.isBlank(),
                new ChatConfig(envBaseUrl, envApiKey, wikiModel.isBlank() ? "gpt-4o-mini" : wikiModel));
    }

    private static String valueOrDefault(Map<String, Object> row, String field, String fallback) {
        String value = (String) row.get(field);
        return value == null || value.isBlank() ? fallback : value;
    }

    public record GroupConfig(String baseUrl, String apiKey, String embeddingModel, int embedDim,
                              boolean enabled, ChatConfig chat) {
    }

    public record ChatConfig(String baseUrl, String apiKey, String model) {
        public boolean enabled() {
            return !apiKey.isBlank();
        }
    }
}
