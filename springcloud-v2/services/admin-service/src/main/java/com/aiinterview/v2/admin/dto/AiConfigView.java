package com.aiinterview.v2.admin.dto;

/**
 * AI 配置视图：不回传明文 apiKey，仅告知是否已配置。
 */
public record AiConfigView(String provider, String baseUrl, String model, String answerModel,
                           String judgeModel, String asrModel, String embeddingModel, boolean apiKeyConfigured) {
}
