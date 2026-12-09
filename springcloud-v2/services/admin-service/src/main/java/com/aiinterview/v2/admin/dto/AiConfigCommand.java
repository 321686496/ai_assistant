package com.aiinterview.v2.admin.dto;

/**
 * AI 配置更新请求：apiKey 仅在非空时由下游覆盖，留空表示保持不变。
 */
public record AiConfigCommand(String provider, String baseUrl, String model, String answerModel,
                              String judgeModel, String asrModel, String embeddingModel, String apiKey) {
}
