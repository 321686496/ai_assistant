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
    private volatile GroupConfig cached;
    private volatile long cachedAt;

    public AiGroupConfigProvider(JdbcTemplate jdbcTemplate,
                                 @Value("${ai.security.internal-token:dev-only-secret-change-me-please}") String internalToken,
                                 @Value("${ai.knowledge.ai-base-url:https://api.openai.com/v1}") String envBaseUrl,
                                 @Value("${ai.knowledge.ai-api-key:}") String envApiKey,
                                 @Value("${ai.knowledge.embedding-model:text-embedding-3-small}") String envModel,
                                 @Value("${ai.knowledge.embed-dim:1536}") int envDim) {
        this.jdbcTemplate = jdbcTemplate;
        this.internalToken = internalToken;
        this.envBaseUrl = envBaseUrl;
        this.envApiKey = envApiKey;
        this.envModel = envModel;
        this.envDim = envDim;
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
                    "SELECT base_url, api_key_enc, embedding_model, embed_dim "
                            + "FROM ai.ai_config_group WHERE enabled = TRUE LIMIT 1");
            if (!rows.isEmpty()) {
                Map<String, Object> row = rows.get(0);
                String apiKey = CryptoUtil.decrypt(String.valueOf(row.getOrDefault("api_key_enc", "")), internalToken);
                return new GroupConfig(
                        String.valueOf(row.getOrDefault("base_url", envBaseUrl)),
                        apiKey,
                        String.valueOf(row.getOrDefault("embedding_model", envModel)),
                        row.get("embed_dim") instanceof Number number ? number.intValue() : envDim,
                        !apiKey.isBlank());
            }
        } catch (Exception e) {
            log.debug("读取 AI 配置组失败，回退环境变量: {}", e.getMessage());
        }
        return new GroupConfig(envBaseUrl, envApiKey, envModel, envDim, !envApiKey.isBlank());
    }

    public record GroupConfig(String baseUrl, String apiKey, String embeddingModel, int embedDim,
                              boolean enabled) {
    }
}
