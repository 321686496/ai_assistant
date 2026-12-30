package com.aiinterview.v2.ai.assistant;

import com.aiinterview.v2.ai.assistant.AgentToolCatalog.BuiltinTool;
import com.aiinterview.v2.ai.assistant.AgentToolCatalog.Scope;
import com.aiinterview.v2.ai.assistant.entity.AgentToolSetting;
import com.aiinterview.v2.ai.assistant.entity.CustomAgentTool;
import com.aiinterview.v2.ai.assistant.repository.AgentToolSettingRepository;
import com.aiinterview.v2.ai.assistant.repository.CustomAgentToolRepository;
import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.common.util.CryptoUtil;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.agent.tool.ToolSpecification;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * 智能体工具统一配置中心：内置工具启停/描述覆盖 + 自定义 HTTP/Webhook 工具 CRUD。
 * 后台变更主动失效缓存，下一条对话立即生效；60s TTL 兜底多实例最终一致。
 * 单轮对话在开始时取一次快照，避免中途配置变更破坏工具调用上下文。
 */
@Service
public class AgentToolRegistry {

    private static final Logger log = LoggerFactory.getLogger(AgentToolRegistry.class);
    private static final long CACHE_TTL_MS = 60_000L;
    private static final Pattern TOOL_NAME = Pattern.compile("^[a-z][a-z0-9_]{1,63}$");
    private static final List<String> HTTP_METHODS = List.of("GET", "POST", "PUT", "PATCH", "DELETE");
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final DateTimeFormatter TIME_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(java.time.ZoneOffset.UTC);

    private final AgentToolSettingRepository settingRepository;
    private final CustomAgentToolRepository customRepository;
    private final String internalToken;

    private volatile Snapshot cached;

    public AgentToolRegistry(AgentToolSettingRepository settingRepository,
                             CustomAgentToolRepository customRepository,
                             @Value("${ai.security.internal-token:dev-only-secret-change-me-please}") String internalToken) {
        this.settingRepository = settingRepository;
        this.customRepository = customRepository;
        this.internalToken = internalToken;
    }

    /** 取当前生效快照（ dialogues 开始时调用一次）。 */
    public Snapshot snapshot() {
        Snapshot current = cached;
        if (current != null && System.currentTimeMillis() - current.createdAt() < CACHE_TTL_MS) {
            return current;
        }
        synchronized (this) {
            if (cached != null && System.currentTimeMillis() - cached.createdAt() < CACHE_TTL_MS) {
                return cached;
            }
            cached = load();
            return cached;
        }
    }

    public void invalidate() {
        cached = null;
    }

    // ---------- 后台管理：列表 ----------

    /** 后台工具清单：内置（全量）+ 自定义（全量），含启用状态。 */
    @Transactional(readOnly = true)
    public List<ToolView> listTools() {
        seedBuiltins();
        Map<String, AgentToolSetting> settings = new LinkedHashMap<>();
        settingRepository.findAll().forEach(setting -> settings.put(setting.getName(), setting));
        List<ToolView> views = new ArrayList<>();
        for (BuiltinTool builtin : AgentToolCatalog.list()) {
            AgentToolSetting setting = settings.get(builtin.name());
            boolean enabled = setting == null || setting.isEnabled();
            String description = setting != null && setting.getDescriptionOverride() != null
                    && !setting.getDescriptionOverride().isBlank()
                    ? setting.getDescriptionOverride() : builtin.description();
            views.add(new ToolView("", builtin.name(), builtin.scope().name(), description,
                    builtin.parametersSchema(), enabled, true, builtin.highRisk(),
                    null, null, null, null, "", "",
                    setting == null || setting.getUpdatedAt() == null ? "" : format(setting.getUpdatedAt())));
        }
        for (CustomAgentTool custom : customRepository.findAllByOrderByNameAsc()) {
            views.add(toView(custom));
        }
        views.sort(Comparator.comparing(ToolView::scope).thenComparing(ToolView::name));
        return views;
    }

    // ---------- 后台管理：内置工具 ----------

    @Transactional
    public ToolView setBuiltinEnabled(String name, boolean enabled) {
        BuiltinTool builtin = requireBuiltin(name);
        AgentToolSetting setting = settingRepository.findById(name)
                .orElseGet(() -> new AgentToolSetting(name, enabled, null));
        setting.setEnabled(enabled);
        setting.touch();
        settingRepository.save(setting);
        invalidate();
        log.info("内置智能体工具配置变更 name={} enabled={}", name, enabled);
        return listTools().stream().filter(view -> view.name().equals(name)).findFirst().orElseThrow();
    }

    @Transactional
    public ToolView updateBuiltinDescription(String name, String description) {
        BuiltinTool builtin = requireBuiltin(name);
        String override = description == null || description.isBlank() ? null : description.trim();
        if (override != null && override.length() > 500) {
            throw BusinessException.badRequest("INVALID_TOOL_DESCRIPTION", "工具描述不能超过 500 字");
        }
        AgentToolSetting setting = settingRepository.findById(name)
                .orElseGet(() -> new AgentToolSetting(name, true, override));
        setting.setDescriptionOverride(override);
        setting.touch();
        settingRepository.save(setting);
        invalidate();
        return listTools().stream().filter(view -> view.name().equals(name)).findFirst().orElseThrow();
    }

    // ---------- 后台管理：自定义工具 ----------

    @Transactional
    public ToolView createCustom(CustomToolCommand command) {
        validateCommand(command, null);
        CustomAgentTool entity = new CustomAgentTool();
        entity.setId(UUID.randomUUID().toString());
        applyCommand(entity, command);
        entity.setCreatedAt(Instant.now());
        entity.setUpdatedAt(Instant.now());
        customRepository.save(entity);
        invalidate();
        log.info("自定义智能体工具已创建 name={} scope={} url={}", entity.getName(), entity.getScope(), entity.getUrl());
        return toView(entity);
    }

    @Transactional
    public ToolView updateCustom(String id, CustomToolCommand command) {
        CustomAgentTool entity = customRepository.findById(id)
                .orElseThrow(() -> BusinessException.notFound("TOOL_NOT_FOUND", "自定义工具不存在"));
        validateCommand(command, entity);
        applyCommand(entity, command);
        entity.touch();
        customRepository.save(entity);
        invalidate();
        return toView(entity);
    }

    @Transactional
    public void deleteCustom(String id) {
        CustomAgentTool entity = customRepository.findById(id)
                .orElseThrow(() -> BusinessException.notFound("TOOL_NOT_FOUND", "自定义工具不存在"));
        customRepository.delete(entity);
        invalidate();
    }

    @Transactional
    public ToolView setCustomEnabled(String id, boolean enabled) {
        CustomAgentTool entity = customRepository.findById(id)
                .orElseThrow(() -> BusinessException.notFound("TOOL_NOT_FOUND", "自定义工具不存在"));
        entity.setEnabled(enabled);
        entity.touch();
        customRepository.save(entity);
        invalidate();
        return toView(entity);
    }

    /** 按工具名获取已启用的自定义工具配置（执行分发与高危确认使用）。 */
    public CustomToolConfig enabledCustom(String name) {
        ResolvedTool resolved = snapshot().find(name);
        return resolved == null || resolved.custom() == null ? null : resolved.custom();
    }

    /** 按 id 获取自定义工具配置（含已停用，供后台测试调用）。 */
    @Transactional(readOnly = true)
    public CustomToolConfig customById(String id) {
        CustomAgentTool entity = customRepository.findById(id)
                .orElseThrow(() -> BusinessException.notFound("TOOL_NOT_FOUND", "自定义工具不存在"));
        return toConfig(entity);
    }

    public boolean isHighRisk(String name) {
        ResolvedTool resolved = snapshot().find(name);
        return resolved != null && resolved.highRisk();
    }

    // ---------- 内部加载与校验 ----------

    @Transactional
    protected void seedBuiltins() {
        List<AgentToolSetting> existing = settingRepository.findAll();
        if (existing.size() >= AgentToolCatalog.all().size()) {
            return;
        }
        java.util.Set<String> names = new java.util.HashSet<>();
        existing.forEach(setting -> names.add(setting.getName()));
        List<AgentToolSetting> missing = new ArrayList<>();
        for (BuiltinTool builtin : AgentToolCatalog.list()) {
            if (!names.contains(builtin.name())) {
                missing.add(new AgentToolSetting(builtin.name(), true, null));
            }
        }
        if (!missing.isEmpty()) {
            settingRepository.saveAll(missing);
            invalidate();
        }
    }

    private Snapshot load() {
        seedBuiltins();
        Map<String, AgentToolSetting> settings = new LinkedHashMap<>();
        settingRepository.findAll().forEach(setting -> settings.put(setting.getName(), setting));
        List<ResolvedTool> tools = new ArrayList<>();
        for (BuiltinTool builtin : AgentToolCatalog.list()) {
            AgentToolSetting setting = settings.get(builtin.name());
            if (setting != null && !setting.isEnabled()) {
                continue;
            }
            String description = setting != null && setting.getDescriptionOverride() != null
                    && !setting.getDescriptionOverride().isBlank()
                    ? setting.getDescriptionOverride() : builtin.description();
            tools.add(new ResolvedTool(builtin.name(), builtin.scope(), description,
                    builtin.parametersSchema(), builtin.highRisk(), true, null));
        }
        for (CustomAgentTool custom : customRepository.findAllByOrderByNameAsc()) {
            if (!custom.isEnabled()) {
                continue;
            }
            tools.add(new ResolvedTool(custom.getName(), parseScope(custom.getScope()), custom.getDescription(),
                    MAPPER.valueToTree(custom.getParametersSchema()).toString(), custom.isHighRisk(),
                    false, toConfig(custom)));
        }
        return new Snapshot(Instant.now().toEpochMilli(), List.copyOf(tools));
    }

    private CustomToolConfig toConfig(CustomAgentTool entity) {
        Map<String, String> headers = entity.getHeadersEnc() == null || entity.getHeadersEnc().isEmpty()
                ? Map.of() : parseHeaders(CryptoUtil.decrypt(entity.getHeadersEnc(), headerSecret()));
        return new CustomToolConfig(entity.getId(), entity.getName(), entity.getScope(),
                entity.getHttpMethod(), entity.getUrl(), headers, entity.getBodyTemplate(),
                entity.getTimeoutMs(), entity.isHighRisk());
    }

    private String headerSecret() {
        return internalToken;
    }

    private void validateCommand(CustomToolCommand command, CustomAgentTool existing) {
        String name = command.name() == null ? "" : command.name().trim();
        if (!TOOL_NAME.matcher(name).matches()) {
            throw BusinessException.badRequest("INVALID_TOOL_NAME",
                    "工具名须以小写字母开头，仅含小写字母、数字与下划线，长度 2~64");
        }
        if (AgentToolCatalog.get(name) != null) {
            throw BusinessException.badRequest("TOOL_NAME_CONFLICT", "工具名与内置工具冲突：" + name);
        }
        if ((existing == null || !name.equals(existing.getName())) && customRepository.existsByName(name)) {
            throw BusinessException.badRequest("TOOL_NAME_CONFLICT", "工具名已存在：" + name);
        }
        if (command.description() == null || command.description().isBlank()) {
            throw BusinessException.badRequest("EMPTY_TOOL_DESCRIPTION", "工具描述不能为空");
        }
        if (command.description().length() > 500) {
            throw BusinessException.badRequest("INVALID_TOOL_DESCRIPTION", "工具描述不能超过 500 字");
        }
        JsonSchemaCodec.validateSchema(command.parametersSchema());
        String method = command.httpMethod() == null ? "POST" : command.httpMethod().trim().toUpperCase(Locale.ROOT);
        if (!HTTP_METHODS.contains(method)) {
            throw BusinessException.badRequest("INVALID_HTTP_METHOD", "仅支持 GET/POST/PUT/PATCH/DELETE");
        }
        String url = command.url() == null ? "" : command.url().trim();
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            throw BusinessException.badRequest("INVALID_TOOL_URL", "工具 URL 必须以 http:// 或 https:// 开头");
        }
        if (url.length() > 512) {
            throw BusinessException.badRequest("INVALID_TOOL_URL", "工具 URL 不能超过 512 字符");
        }
        if (command.headersJson() != null && !command.headersJson().isBlank()) {
            parseHeaders(command.headersJson());
        }
        if (command.bodyTemplate() != null && !command.bodyTemplate().isBlank()) {
            try {
                JsonNode node = MAPPER.readTree(command.bodyTemplate());
                if (node == null || !node.isObject()) {
                    throw BusinessException.badRequest("INVALID_BODY_TEMPLATE", "请求体模板必须是 JSON 对象");
                }
            } catch (BusinessException e) {
                throw e;
            } catch (Exception e) {
                throw BusinessException.badRequest("INVALID_BODY_TEMPLATE", "请求体模板不是合法 JSON：" + e.getMessage());
            }
        }
        int timeout = command.timeoutMs() == null ? 5000 : command.timeoutMs();
        if (timeout < 1000 || timeout > 30_000) {
            throw BusinessException.badRequest("INVALID_TOOL_TIMEOUT", "超时时间须在 1000~30000 毫秒之间");
        }
    }

    private void applyCommand(CustomAgentTool entity, CustomToolCommand command) {
        entity.setName(command.name().trim());
        entity.setScope(parseScope(command.scope()).name());
        entity.setDescription(command.description().trim());
        entity.setParametersSchema(parseSchemaMap(command.parametersSchema()));
        entity.setHttpMethod(command.httpMethod().trim().toUpperCase(Locale.ROOT));
        entity.setUrl(command.url().trim());
        if (command.headersJson() != null && !command.headersJson().isBlank()) {
            entity.setHeadersEnc(CryptoUtil.encrypt(command.headersJson().trim(), headerSecret()));
        }
        entity.setBodyTemplate(command.bodyTemplate() == null || command.bodyTemplate().isBlank()
                ? null : command.bodyTemplate().trim());
        entity.setTimeoutMs(command.timeoutMs() == null ? 5000 : command.timeoutMs());
        entity.setEnabled(command.enabled() == null || command.enabled());
        entity.setHighRisk(Boolean.TRUE.equals(command.highRisk()));
        entity.setRemark(command.remark() == null ? "" : command.remark().trim());
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> parseSchemaMap(String json) {
        try {
            return MAPPER.readValue(json, Map.class);
        } catch (Exception e) {
            throw BusinessException.badRequest("INVALID_TOOL_SCHEMA", "参数 Schema 不是合法 JSON：" + e.getMessage());
        }
    }

    private static Map<String, String> parseHeaders(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            JsonNode node = MAPPER.readTree(json);
            if (node == null || !node.isObject()) {
                throw BusinessException.badRequest("INVALID_TOOL_HEADERS", "请求头必须是 JSON 对象");
            }
            Map<String, String> headers = new LinkedHashMap<>();
            node.fields().forEachRemaining(entry -> {
                String key = entry.getKey();
                if (!key.matches("^[A-Za-z0-9-]{1,64}$")) {
                    throw BusinessException.badRequest("INVALID_TOOL_HEADERS", "非法请求头名称：" + key);
                }
                headers.put(key, entry.getValue().asText(""));
            });
            return headers;
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw BusinessException.badRequest("INVALID_TOOL_HEADERS", "请求头不是合法 JSON：" + e.getMessage());
        }
    }

    private static Scope parseScope(String value) {
        try {
            return Scope.valueOf(value == null || value.isBlank() ? Scope.ASSISTANT.name() : value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw BusinessException.badRequest("INVALID_TOOL_SCOPE", "适用范围仅支持 ASSISTANT/PREPARATION/BOTH");
        }
    }

    private static BuiltinTool requireBuiltin(String name) {
        BuiltinTool builtin = AgentToolCatalog.get(name);
        if (builtin == null) {
            throw BusinessException.notFound("TOOL_NOT_FOUND", "内置工具不存在：" + name);
        }
        return builtin;
    }

    private static String format(Instant instant) {
        return instant == null ? "" : TIME_FORMAT.format(instant);
    }

    private ToolView toView(CustomAgentTool entity) {
        Map<String, String> headers = parseHeaders(CryptoUtil.decrypt(entity.getHeadersEnc(), headerSecret()));
        StringBuilder masked = new StringBuilder();
        headers.forEach((key, value) -> {
            if (masked.length() > 0) masked.append(", ");
            masked.append(key).append("=").append(mask(value));
        });
        return new ToolView(entity.getId(), entity.getName(), entity.getScope(), entity.getDescription(),
                MAPPER.valueToTree(entity.getParametersSchema()).toString(), entity.isEnabled(), false,
                entity.isHighRisk(), entity.getHttpMethod(), entity.getUrl(), entity.getBodyTemplate(),
                entity.getTimeoutMs(), entity.getRemark(), masked.toString(), format(entity.getUpdatedAt()));
    }

    private static String mask(String value) {
        if (value == null || value.isEmpty()) return "";
        return value.length() <= 4 ? "****" : "***" + value.substring(value.length() - 4);
    }

    // ---------- 对外记录 ----------

    public record CustomToolConfig(String id, String name, String scope, String httpMethod, String url,
                                   Map<String, String> headers, String bodyTemplate, int timeoutMs,
                                   boolean highRisk) {
    }

    public record ResolvedTool(String name, Scope scope, String description, String parametersSchema,
                               boolean highRisk, boolean builtin, CustomToolConfig custom) {
        public ToolSpecification toSpecification() {
            return JsonSchemaCodec.toSpecification(name, description, parametersSchema);
        }
    }

    public record Snapshot(long createdAt, List<ResolvedTool> tools) {

        public List<ResolvedTool> tools(Scope scope) {
            return tools.stream()
                    .filter(tool -> tool.scope() == Scope.BOTH || tool.scope() == scope)
                    .toList();
        }

        public List<ToolSpecification> specifications(Scope scope) {
            return tools(scope).stream().map(ResolvedTool::toSpecification).toList();
        }

        public ResolvedTool find(String name) {
            for (ResolvedTool tool : tools) {
                if (tool.name().equals(name)) {
                    return tool;
                }
            }
            return null;
        }
    }

    public record ToolView(String id, String name, String scope, String description, String parametersSchema,
                           boolean enabled, boolean builtin, boolean highRisk,
                           String httpMethod, String url, String bodyTemplate, Integer timeoutMs, String remark,
                           String headersMasked, String updatedAt) {
    }

    public record CustomToolCommand(String name, String scope, String description, String parametersSchema,
                                    String httpMethod, String url, String headersJson, String bodyTemplate,
                                    Integer timeoutMs, Boolean enabled, Boolean highRisk, String remark) {
    }
}
