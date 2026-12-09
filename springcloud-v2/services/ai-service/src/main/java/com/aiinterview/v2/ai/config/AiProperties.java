package com.aiinterview.v2.ai.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * 环境变量提供的 AI 默认配置；数据库中的配置项优先级更高。
 */
@ConfigurationProperties(prefix = "ai.llm")
public record AiProperties(
        String baseUrl,
        String apiKey,
        String chatModel,
        String answerModel,
        String judgeModel,
        String asrModel,
        String embeddingModel,
        Duration timeout
) {

    public AiProperties {
        baseUrl = blankTo(baseUrl, "https://api.openai.com/v1");
        chatModel = blankTo(chatModel, "gpt-4o-mini");
        answerModel = blankTo(answerModel, chatModel);
        judgeModel = blankTo(judgeModel, chatModel);
        asrModel = blankTo(asrModel, "whisper-1");
        embeddingModel = blankTo(embeddingModel, "text-embedding-3-small");
        timeout = timeout == null ? Duration.ofSeconds(60) : timeout;
        apiKey = apiKey == null ? "" : apiKey.trim();
    }

    private static String blankTo(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }
}
