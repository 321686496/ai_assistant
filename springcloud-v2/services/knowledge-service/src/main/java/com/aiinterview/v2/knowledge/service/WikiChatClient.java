package com.aiinterview.v2.knowledge.service;

import com.aiinterview.v2.knowledge.config.AiGroupConfigProvider;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.openai.OpenAiChatModel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/**
 * LLM Wiki 对话模型网关：与 EmbeddingService 同源，从 AI 配置组动态构建
 * OpenAiChatModel（按配置指纹缓存），供 AI 整理入库与 index 索引检索使用。
 */
@Service
public class WikiChatClient {

    private static final Logger log = LoggerFactory.getLogger(WikiChatClient.class);

    private final AiGroupConfigProvider configProvider;
    private final String chatModel;
    private final ConcurrentHashMap<String, OpenAiChatModel> models = new ConcurrentHashMap<>();

    public WikiChatClient(AiGroupConfigProvider configProvider,
                          @Value("${ai.knowledge.chat-model:gpt-4o-mini}") String chatModel) {
        this.configProvider = configProvider;
        this.chatModel = chatModel;
    }

    public boolean available() {
        return configProvider.current().enabled();
    }

    /**
     * 对话调用；失败返回 null（调用方自行降级），不抛异常阻断主流程。
     */
    public String chat(String system, String user) {
        try {
            OpenAiChatModel model = chatModel();
            if (model == null) {
                return null;
            }
            return model.chat(List.of(
                            SystemMessage.from(system),
                            UserMessage.from(user)))
                    .aiMessage().text();
        } catch (Exception e) {
            log.warn("Wiki 对话调用失败: {}", e.getMessage());
            return null;
        }
    }

    private OpenAiChatModel chatModel() {
        AiGroupConfigProvider.GroupConfig config = configProvider.current();
        if (!config.enabled()) {
            return null;
        }
        String trimmed = config.baseUrl().trim();
        final String root = trimmed.endsWith("/") ? trimmed.substring(0, trimmed.length() - 1) : trimmed;
        String fingerprint = root + "|" + config.apiKey() + "|" + chatModel;
        return models.computeIfAbsent(fingerprint, ignored -> OpenAiChatModel.builder()
                .baseUrl(root)
                .apiKey(config.apiKey())
                .modelName(chatModel)
                .temperature(0.3)
                .maxTokens(4096)
                .timeout(Duration.ofSeconds(120))
                .build());
    }
}
