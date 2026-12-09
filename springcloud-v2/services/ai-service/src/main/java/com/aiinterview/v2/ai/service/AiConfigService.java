package com.aiinterview.v2.ai.service;

import com.aiinterview.v2.ai.config.AiProperties;
import com.aiinterview.v2.ai.entity.AiSetting;
import com.aiinterview.v2.ai.repository.AiSettingRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * AI 配置读取与更新：数据库覆盖值优先，未配置项回退到环境变量默认值。
 */
@Service
public class AiConfigService {

    private static final String BASE_URL = "base_url";
    private static final String API_KEY = "api_key";
    private static final String PROVIDER = "provider";
    private static final String CHAT_MODEL = "chat_model";
    private static final String ANSWER_MODEL = "answer_model";
    private static final String JUDGE_MODEL = "judge_model";
    private static final String ASR_MODEL = "asr_model";
    private static final String EMBEDDING_MODEL = "embedding_model";

    private final AiSettingRepository repository;
    private final AiProperties defaults;
    private volatile Snapshot cache;

    public AiConfigService(AiSettingRepository repository, AiProperties defaults) {
        this.repository = repository;
        this.defaults = defaults;
    }

    public Snapshot snapshot() {
        Snapshot current = cache;
        if (current != null) {
            return current;
        }
        synchronized (this) {
            if (cache == null) {
                cache = load();
            }
            return cache;
        }
    }

    public ConfigView view() {
        Snapshot s = snapshot();
        return new ConfigView(s.provider(), s.baseUrl(), s.chatModel(), s.answerModel(), s.judgeModel(),
                s.asrModel(), s.embeddingModel(), !s.apiKey().isBlank());
    }

    @Transactional
    public ConfigView update(ConfigCommand command) {
        Map<String, String> values = new LinkedHashMap<>();
        putIfPresent(values, PROVIDER, command.provider());
        putIfPresent(values, BASE_URL, command.baseUrl());
        putIfPresent(values, CHAT_MODEL, command.chatModel());
        putIfPresent(values, ANSWER_MODEL, command.answerModel());
        putIfPresent(values, JUDGE_MODEL, command.judgeModel());
        putIfPresent(values, ASR_MODEL, command.asrModel());
        putIfPresent(values, EMBEDDING_MODEL, command.embeddingModel());
        // 空字符串表示“保持不变”，避免前端回显时覆盖真实密钥
        if (command.apiKey() != null && !command.apiKey().isBlank()) {
            values.put(API_KEY, command.apiKey().trim());
        }
        values.forEach((key, value) -> repository.findById(key)
                .ifPresentOrElse(setting -> setting.setValue(value),
                        () -> repository.save(new AiSetting(key, value))));
        synchronized (this) {
            cache = load();
        }
        return view();
    }

    private Snapshot load() {
        Map<String, String> stored = new LinkedHashMap<>();
        repository.findAll().forEach(setting -> stored.put(setting.getKey(), setting.getValue()));
        return new Snapshot(
                value(stored, PROVIDER, "openai-compatible"),
                value(stored, BASE_URL, defaults.baseUrl()),
                value(stored, API_KEY, defaults.apiKey()),
                value(stored, CHAT_MODEL, defaults.chatModel()),
                value(stored, ANSWER_MODEL, defaults.answerModel()),
                value(stored, JUDGE_MODEL, defaults.judgeModel()),
                value(stored, ASR_MODEL, defaults.asrModel()),
                value(stored, EMBEDDING_MODEL, defaults.embeddingModel())
        );
    }

    private static String value(Map<String, String> stored, String key, String fallback) {
        String value = stored.get(key);
        return value == null || value.isBlank() ? fallback : value.trim();
    }

    private static void putIfPresent(Map<String, String> values, String key, String value) {
        if (value != null && !value.isBlank()) {
            values.put(key, value.trim());
        }
    }

    public record Snapshot(String provider, String baseUrl, String apiKey, String chatModel,
                           String answerModel, String judgeModel, String asrModel, String embeddingModel) {
    }

    public record ConfigView(String provider, String baseUrl, String chatModel, String answerModel,
                             String judgeModel, String asrModel, String embeddingModel,
                             boolean apiKeyConfigured) {
    }

    public record ConfigCommand(String provider, String baseUrl, String apiKey, String chatModel,
                                String answerModel, String judgeModel, String asrModel,
                                String embeddingModel) {
    }
}
