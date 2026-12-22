package com.aiinterview.v2.ai.service;

import com.aiinterview.v2.ai.config.AiProperties;
import com.aiinterview.v2.ai.entity.AiConfigGroup;
import com.aiinterview.v2.ai.repository.AiConfigGroupRepository;
import com.aiinterview.v2.ai.repository.AiSettingRepository;
import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.common.util.CryptoUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * AI 配置组：多组配置管理，仅一组启用全局生效。
 * 启用组读取带 60s TTL 缓存；首次启动从环境变量与旧 ai_settings 播种"默认配置"。
 */
@Service
public class AiConfigGroupService {

    private static final Logger log = LoggerFactory.getLogger(AiConfigGroupService.class);
    private static final long CACHE_TTL_MS = 60_000;

    private final AiConfigGroupRepository repository;
    private final AiSettingRepository settingRepository;
    private final AiProperties defaults;
    private final String internalToken;
    /** 启用组缓存（60s TTL），配置变更时主动失效 */
    private volatile long cachedAt;
    private volatile AiConfigGroup cachedGroup;

    public AiConfigGroupService(AiConfigGroupRepository repository, AiSettingRepository settingRepository,
                                AiProperties defaults,
                                @Value("${ai.security.internal-token:dev-only-secret-change-me-please}") String internalToken) {
        this.repository = repository;
        this.settingRepository = settingRepository;
        this.defaults = defaults;
        this.internalToken = internalToken;
    }

    // ---------- 运行时快照（AiGateway 消费） ----------

    public enum ModelRole {
        chat, answer, judge, asr, embedding
    }

    public ModelConfig modelConfig(ModelRole role) {
        return modelConfig(currentGroup(), role, true);
    }

    public ModelConfig sharedChatConfig() {
        return modelConfig(currentGroup(), ModelRole.chat, false);
    }

    private ModelConfig modelConfig(AiConfigGroup group, ModelRole role, boolean useIndependentPlatform) {
        String defaultModel = switch (role) {
            case chat -> defaults.chatModel();
            case answer -> defaults.answerModel();
            case judge -> defaults.judgeModel();
            case asr -> defaults.asrModel();
            case embedding -> defaults.embeddingModel();
        };
        if (group == null) {
            return new ModelConfig(defaults.baseUrl(), "", defaultModel);
        }
        String model = switch (role) {
            case chat -> group.getChatModel();
            case answer -> group.getAnswerModel();
            case judge -> group.getJudgeModel();
            case asr -> group.getAsrModel();
            case embedding -> group.getEmbeddingModel();
        };
        AiConfigGroup.Platform platform = useIndependentPlatform ? group.getPlatforms().get(role.name()) : null;
        String baseUrl = platform == null ? firstNonBlank(group.getBaseUrl(), defaults.baseUrl()) : platform.baseUrl();
        String encryptedKey = platform == null ? group.getApiKeyEnc() : platform.apiKeyEnc();
        return new ModelConfig(baseUrl, CryptoUtil.decrypt(encryptedKey, internalToken), firstNonBlank(model, defaultModel));
    }

    private AiConfigGroup currentGroup() {
        long now = System.currentTimeMillis();
        AiConfigGroup group = cachedGroup;
        if (group != null && now - cachedAt < CACHE_TTL_MS) {
            return group;
        }
        synchronized (this) {
            if (cachedGroup != null && System.currentTimeMillis() - cachedAt < CACHE_TTL_MS) {
                return cachedGroup;
            }
            AiConfigGroup latest = repository.findByEnabledTrue().orElse(null);
            if (latest == null) {
                seedIfEmpty();
                latest = repository.findByEnabledTrue().orElse(null);
            }
            cachedGroup = latest;
            cachedAt = System.currentTimeMillis();
            return latest;
        }
    }

    /** 无任何配置组时：环境变量 + 旧 ai_settings 播种"默认配置"并启用，保证升级平滑。 */
    @Transactional
    public void seedIfEmpty() {
        if (repository.count() > 0) {
            return;
        }
        Map<String, String> legacy = new LinkedHashMap<>();
        settingRepository.findAll().forEach(setting -> legacy.put(setting.getKey(), setting.getValue()));
        AiConfigGroup group = new AiConfigGroup();
        applyFields(group, new AiGroupCommand("默认配置",
                legacy.getOrDefault("base_url", defaults.baseUrl()), legacy.get("api_key"),
                legacy.getOrDefault("chat_model", defaults.chatModel()),
                legacy.getOrDefault("answer_model", defaults.answerModel()),
                legacy.getOrDefault("judge_model", defaults.judgeModel()),
                legacy.getOrDefault("asr_model", defaults.asrModel()),
                legacy.getOrDefault("embedding_model", defaults.embeddingModel()),
                null, "首次启动自动播种", null));
        group.setEnabled(true);
        save(group);
        log.info("已从环境变量/旧配置播种默认 AI 配置组 id={}", group.getId());
    }

    // ---------- 管理端 CRUD ----------

    public List<AiGroupView> list() {
        seedIfEmpty();
        List<AiGroupView> views = new ArrayList<>();
        for (AiConfigGroup group : repository.findAllByOrderByCreatedAtAsc()) {
            views.add(toView(group));
        }
        return views;
    }

    @Transactional
    public AiGroupView create(AiGroupCommand command) {
        AiConfigGroup group = new AiConfigGroup();
        applyFields(group, command);
        save(group);
        return toView(group);
    }

    @Transactional
    public AiGroupView update(String id, AiGroupCommand command) {
        AiConfigGroup group = repository.findById(id)
                .orElseThrow(() -> BusinessException.notFound("GROUP_NOT_FOUND", "配置组不存在"));
        applyFields(group, command);
        group.touch();
        repository.save(group);
        invalidate();
        return toView(group);
    }

    @Transactional
    public void delete(String id) {
        AiConfigGroup group = repository.findById(id)
                .orElseThrow(() -> BusinessException.notFound("GROUP_NOT_FOUND", "配置组不存在"));
        if (group.isEnabled()) {
            throw BusinessException.badRequest("GROUP_ENABLED", "启用中的配置组不可删除，请先启用其他配置组");
        }
        repository.delete(group);
    }

    @Transactional
    public AiGroupView enable(String id) {
        AiConfigGroup target = repository.findById(id)
                .orElseThrow(() -> BusinessException.notFound("GROUP_NOT_FOUND", "配置组不存在"));
        // 先全部下线再启用目标，避免 partial unique index 冲突。
        // target 先加载会先入队，必须先把下线 UPDATE 冲刷到数据库，
        // 否则事务 flush 时按入队顺序先执行 target 的 enabled=true 更新，
        // 会与仍处于启用态的其他行触发 uk_ai_config_group_enabled 冲突
        for (AiConfigGroup group : repository.findAll()) {
            if (group.isEnabled()) {
                group.setEnabled(false);
                group.touch();
                repository.save(group);
            }
        }
        repository.flush();
        target.setEnabled(true);
        target.touch();
        repository.save(target);
        invalidate();
        return toView(target);
    }

    /** 试连通：用该组配置发一次最小对话请求，返回耗时与错误信息。 */
    public TestResult test(String id) {
        AiConfigGroup group = repository.findById(id)
                .orElseThrow(() -> BusinessException.notFound("GROUP_NOT_FOUND", "配置组不存在"));
        ModelConfig config = modelConfig(group, ModelRole.chat, true);
        if (config.apiKey().isBlank()) {
            return new TestResult(false, 0, "未配置 API Key");
        }
        long start = System.currentTimeMillis();
        try {
            dev.langchain4j.model.openai.OpenAiChatModel probe = dev.langchain4j.model.openai.OpenAiChatModel.builder()
                    .baseUrl(normalize(config.baseUrl()))
                    .apiKey(config.apiKey())
                    .modelName(config.model())
                    .temperature(0.0)
                    // 推理模型思考过程会占用输出 token，16 太小容易返回空内容导致试连通误报
                    .maxTokens(128)
                    .timeout(java.time.Duration.ofSeconds(20))
                    .build();
            String reply = probe.chat("ping");
            long latency = System.currentTimeMillis() - start;
            return new TestResult(reply != null && !reply.isBlank(), latency,
                    reply == null || reply.isBlank() ? "模型返回为空" : "");
        } catch (Exception e) {
            return new TestResult(false, System.currentTimeMillis() - start, e.getMessage());
        }
    }

    // ---------- 内部工具 ----------

    private void applyFields(AiConfigGroup group, AiGroupCommand command) {
        if (command.name() == null || command.name().isBlank()) {
            throw BusinessException.badRequest("EMPTY_NAME", "配置组名称不能为空");
        }
        group.setId(group.getId() == null ? UUID.randomUUID().toString() : group.getId());
        group.setName(command.name().trim());
        group.setBaseUrl(command.baseUrl() == null ? "" : command.baseUrl().trim());
        group.setChatModel(orDefault(command.chatModel(), defaults.chatModel()));
        group.setAnswerModel(orDefault(command.answerModel(), defaults.answerModel()));
        group.setJudgeModel(orDefault(command.judgeModel(), defaults.judgeModel()));
        group.setAsrModel(orDefault(command.asrModel(), defaults.asrModel()));
        group.setEmbeddingModel(orDefault(command.embeddingModel(), defaults.embeddingModel()));
        group.setEmbedDim(command.embedDim() == null || command.embedDim() <= 0 ? 1536 : command.embedDim());
        group.setRemark(command.remark() == null ? "" : command.remark().trim());
        // apiKey 仅在非空时覆盖（留空保持不变）
        if (command.apiKey() != null && !command.apiKey().isBlank()) {
            group.setApiKeyEnc(CryptoUtil.encrypt(command.apiKey().trim(), internalToken));
        }
        if (command.platforms() != null) {
            Map<String, AiConfigGroup.Platform> platforms = new LinkedHashMap<>();
            command.platforms().forEach((role, platform) -> {
                String baseUrl = platform == null ? "" : firstNonBlank(platform.baseUrl(), "");
                if (!baseUrl.startsWith("https://") && !baseUrl.startsWith("http://")) {
                    throw BusinessException.badRequest("INVALID_PLATFORM_URL", "独立平台需要填写 HTTP 或 HTTPS Base URL");
                }
                AiConfigGroup.Platform saved = group.getPlatforms().get(role.name());
                String key = firstNonBlank(platform.apiKey(), "");
                if (key.isEmpty() && (saved == null || !saved.baseUrl().equals(baseUrl))) {
                    throw BusinessException.badRequest("EMPTY_PLATFORM_KEY", "新增或更换独立平台时需要填写 API Key");
                }
                String encryptedKey = key.isEmpty() ? saved.apiKeyEnc() : CryptoUtil.encrypt(key, internalToken);
                platforms.put(role.name(), new AiConfigGroup.Platform(baseUrl, encryptedKey));
            });
            group.setPlatforms(platforms);
        }
        Instant now = Instant.now();
        if (group.getCreatedAt() == null) {
            group.setCreatedAt(now);
        }
        group.setUpdatedAt(now);
    }

    private void save(AiConfigGroup group) {
        repository.save(group);
        invalidate();
    }

    private void invalidate() {
        cachedGroup = null;
        cachedAt = 0;
    }

    private AiGroupView toView(AiConfigGroup group) {
        Map<String, PlatformView> platforms = new LinkedHashMap<>();
        group.getPlatforms().forEach((role, platform) -> platforms.put(role,
                new PlatformView(platform.baseUrl(), maskKey(platform.apiKeyEnc()))));
        return new AiGroupView(group.getId(), group.getName(), group.getBaseUrl(),
                group.getChatModel(), group.getAnswerModel(), group.getJudgeModel(), group.getAsrModel(),
                group.getEmbeddingModel(), group.getEmbedDim(), group.isEnabled(), maskKey(group.getApiKeyEnc()),
                group.getRemark(), platforms);
    }

    private String maskKey(String encrypted) {
        String plain = CryptoUtil.decrypt(encrypted, internalToken);
        if (plain.isBlank()) {
            return "";
        }
        return plain.length() <= 4 ? "****" : "***" + plain.substring(plain.length() - 4);
    }

    private static String normalize(String baseUrl) {
        String root = firstNonBlank(baseUrl, "https://api.openai.com/v1").trim();
        return root.endsWith("/") ? root.substring(0, root.length() - 1) : root;
    }

    private static String firstNonBlank(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }

    private static String orDefault(String value, String fallback) {
        return firstNonBlank(value, fallback);
    }

    public record ModelConfig(String baseUrl, String apiKey, String model) {
    }

    public record PlatformView(String baseUrl, String apiKeyMasked) {
    }

    public record PlatformCommand(String baseUrl, String apiKey) {
    }

    public record AiGroupView(String id, String name, String baseUrl, String chatModel, String answerModel,
                              String judgeModel, String asrModel, String embeddingModel, int embedDim,
                              boolean enabled, String apiKeyMasked, String remark, Map<String, PlatformView> platforms) {
    }

    public record AiGroupCommand(String name, String baseUrl, String apiKey, String chatModel,
                                 String answerModel, String judgeModel, String asrModel,
                                 String embeddingModel, Integer embedDim, String remark,
                                 Map<ModelRole, PlatformCommand> platforms) {
    }

    public record TestResult(boolean ok, long latencyMs, String error) {
    }
}
