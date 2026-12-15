package com.aiinterview.v2.ai.career;

import com.aiinterview.v2.ai.service.AiConfigGroupService;
import com.aiinterview.v2.ai.service.AiGateway;
import com.aiinterview.v2.ai.service.JsonExtract;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * career 组 Agent 统一执行器：加载 resources/skills/ 提示词 → AiGateway chat(jsonMode)
 * → JsonExtract 提取 JSON。任何失败统一抛 CareerAgentException（422），由内部端点降级
 * 响应，永不 5xx。无密钥时直接给出固定文案降级（不发起模型调用）。
 */
@Component
public class CareerAgentSupport {

    private static final Logger log = LoggerFactory.getLogger(CareerAgentSupport.class);
    /** 结构化抽取类任务低温输出，保证 JSON 稳定。 */
    static final double TEMPERATURE = 0.2;
    /** 空缺输入的占位说明，提示词据此给安全默认值。 */
    static final String NO_INPUT = "（无）";

    private final AiConfigGroupService configService;
    private final AiGateway gateway;
    private final ObjectMapper mapper;

    public CareerAgentSupport(AiConfigGroupService configService, AiGateway gateway, ObjectMapper mapper) {
        this.configService = configService;
        this.gateway = gateway;
        this.mapper = mapper;
    }

    /**
     * 执行一个 career Agent。
     *
     * @param skillName resources/skills/ 下的模板名（不含 .md）
     * @param userBlock 已组装的用户输入文本块
     * @param maxTokens 输出 token 上限
     */
    public JsonNode run(String skillName, String userBlock, int maxTokens) {
        try {
            String apiKey = configService.modelConfig(AiConfigGroupService.ModelRole.chat).apiKey();
            if (apiKey == null || apiKey.isBlank()) {
                throw new CareerAgentException("AI_NOT_CONFIGURED",
                        "未配置模型密钥：请在「AI 配置管理」启用配置组并填写 API Key 后重试");
            }
            String content = gateway.chat(loadSkill(skillName), userBlock, true, maxTokens, TEMPERATURE, null);
            String json = JsonExtract.extract(content);
            if (json == null || json.isBlank()) {
                throw new CareerAgentException("AI_PARSE_FAILED", "AI 返回内容中未找到 JSON 对象");
            }
            return mapper.readTree(json);
        } catch (CareerAgentException e) {
            throw e;
        } catch (AiGateway.AiUnavailableException e) {
            log.warn("career Agent 模型调用失败 skill={}: {}", skillName, e.getMessage());
            throw new CareerAgentException("AI_UNAVAILABLE", e.getMessage());
        } catch (JsonProcessingException e) {
            throw new CareerAgentException("AI_PARSE_FAILED", "AI 产出不是合法 JSON：" + e.getOriginalMessage());
        } catch (Exception e) {
            log.warn("career Agent 执行异常 skill={}", skillName, e);
            throw new CareerAgentException("AI_UNAVAILABLE", "模型调用失败：" + e.getMessage());
        }
    }

    /** 读取提示词模板；模板缺失属于部署错误，按 422 降级而非 5xx。 */
    String loadSkill(String skillName) {
        try (InputStream stream = CareerAgentSupport.class.getResourceAsStream("/skills/" + skillName + ".md")) {
            if (stream == null) {
                throw new CareerAgentException("AI_PROMPT_MISSING", "提示词模板缺失：" + skillName);
            }
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (CareerAgentException e) {
            throw e;
        } catch (IOException e) {
            throw new CareerAgentException("AI_PROMPT_MISSING", "提示词模板读取失败：" + skillName);
        }
    }

    /** 单个 JSON 输入的紧凑文本；空缺统一输出「（无）」供提示词识别。 */
    public String compact(JsonNode node) {
        return node == null || node.isNull() || node.isMissingNode() ? NO_INPUT : node.toString();
    }

    /** 列表输入（前几轮复盘摘要 / Offer 列表）的紧凑文本。 */
    public String compactList(List<JsonNode> nodes) {
        return nodes == null || nodes.isEmpty() ? NO_INPUT : nodes.toString();
    }

    /** 输入文本截断，保护模型上下文。 */
    static String truncate(String text, int maxChars) {
        String value = text == null ? "" : text;
        return value.length() <= maxChars ? value : value.substring(0, maxChars);
    }
}
