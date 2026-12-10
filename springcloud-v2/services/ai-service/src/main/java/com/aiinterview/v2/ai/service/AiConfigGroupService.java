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

    public Snapshot snapshot() {
        AiConfigGroup group = currentGroup();
        if (group == null) {
            // 依照规格 4.2，使用空密钥触发启发式降级。
            return new Snapshot("openai-compatible", defaults.baseUrl(), "",
                    defaults.chatModel(), defaults.answerModel(), defaults.judgeModel(),
                    defaults.asrModel(), defaults.embeddingModel());
        }
        return new Snapshot(
                "openai-compatible",
                firstNonBlank(group.getBaseUrl(), defaults.baseUrl()),
                CryptoUtil.decrypt(group.getApiKeyEnc(), internalToken),
                firstNonBlank(group.getChatModel(), defaults.chatModel()),
                firstNonBlank(group.getAnswerModel(), defaults.answerModel()),
                firstNonBlank(group.getJudgeModel(), defaults.judgeModel()),
                firstNonBlank(group.getAsrModel(), defaults.asrModel()),
                firstNonBlank(group.getEmbeddingModel(), defaults.embeddingModel()));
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
                null, "首次启动自动播种"));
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
        String apiKey = CryptoUtil.decrypt(group.getApiKeyEnc(), internalToken);
        if (apiKey.isBlank()) {
            return new TestResult(false, 0, "未配置 API Key");
        }
        long start = System.currentTimeMillis();
        try {
            dev.langchain4j.model.openai.OpenAiChatModel probe = dev.langchain4j.model.openai.OpenAiChatModel.builder()
                    .baseUrl(normalize(group.getBaseUrl()))
                    .apiKey(apiKey)
                    .modelName(firstNonBlank(group.getChatModel(), defaults.chatModel()))
                    .temperature(0.0)
                    .maxTokens(16)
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
        String plain = CryptoUtil.decrypt(group.getApiKeyEnc(), internalToken);
        String masked = "";
        if (!plain.isBlank()) {
            masked = plain.length() <= 4 ? "****" : "***" + plain.substring(plain.length() - 4);
        }
        return new AiGroupView(group.getId(), group.getName(), group.getBaseUrl(),
                group.getChatModel(), group.getAnswerModel(), group.getJudgeModel(), group.getAsrModel(),
                group.getEmbeddingModel(), group.getEmbedDim(), group.isEnabled(), masked, group.getRemark());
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

    public record Snapshot(String provider, String baseUrl, String apiKey, String chatModel,
                           String answerModel, String judgeModel, String asrModel, String embeddingModel) {
    }

    public record AiGroupView(String id, String name, String baseUrl, String chatModel, String answerModel,
                              String judgeModel, String asrModel, String embeddingModel, int embedDim,
                              boolean enabled, String apiKeyMasked, String remark) {
    }

    public record AiGroupCommand(String name, String baseUrl, String apiKey, String chatModel,
                                 String answerModel, String judgeModel, String asrModel,
                                 String embeddingModel, Integer embedDim, String remark) {
    }

    public record TestResult(boolean ok, long latencyMs, String error) {
    }
}
