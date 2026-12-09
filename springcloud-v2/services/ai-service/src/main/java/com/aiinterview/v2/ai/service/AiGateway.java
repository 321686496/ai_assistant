package com.aiinterview.v2.ai.service;

import com.aiinterview.v2.ai.config.AiProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 兼容 OpenAI 协议的模型调用网关，并在未配置密钥/调用失败时提供可用的降级策略。
 */
@Service
public class AiGateway {

    private static final Logger log = LoggerFactory.getLogger(AiGateway.class);
    private static final String JUDGE_SYSTEM = """
            你是面试实时助手。判断给定的对话片段中，面试官是否提出了需要候选人回答的问题。
            只输出 JSON，不要解释：{"question": true 或 false, "question_text": "需要回答的问题原文"}
            question_text 只保留问题本身，可合并最近相关的一两句话。""";

    private static final String ANSWER_SYSTEM = """
            你是面试现场的答题助手，帮助候选人在 10 秒内组织出可直接说出口的参考回答。
            要求：
            1) 先给结论，再给 2-3 个要点，口语化、简洁，不超过 %d 字；
            2) 不要复述问题，不要说“作为AI”；
            3) 有参考资料时优先使用其中的事实与数据，没有则基于通用知识回答；
            4) 不确定的内容明确说“这部分了解不深”，不要编造。""";

    private final AiConfigService configService;
    private final AiProperties properties;
    private final ObjectMapper mapper = new ObjectMapper();

    public AiGateway(AiConfigService configService, AiProperties properties) {
        this.configService = configService;
        this.properties = properties;
    }

    // ---------- 对外能力 ----------

    public JudgeOutcome judge(String transcript) {
        if (transcript == null || transcript.isBlank()) {
            return new JudgeOutcome(false, "");
        }
        AiConfigService.Snapshot config = configService.snapshot();
        if (config.apiKey().isBlank()) {
            return heuristicJudge(transcript);
        }
        try {
            String content = chat(config.baseUrl(), config.apiKey(), config.judgeModel(),
                    JUDGE_SYSTEM, "对话片段：\n" + transcript, true, 256, 0.0);
            String json = JsonExtract.extract(content);
            if (json == null) {
                return heuristicJudge(transcript);
            }
            JsonNode node = mapper.readTree(json);
            boolean question = node.path("question").asBoolean(node.path("is_question").asBoolean(false));
            String questionText = node.path("question_text").asText(node.path("questionText").asText(""));
            if (questionText.isBlank()) {
                questionText = lastLine(transcript);
            }
            return new JudgeOutcome(question, questionText);
        } catch (Exception e) {
            log.warn("判定问题失败，降级为启发式：{}", e.getMessage());
            return heuristicJudge(transcript);
        }
    }

    public AnswerOutcome answer(String question, String ragContext, int maxChars) {
        int limit = maxChars <= 0 ? 320 : Math.min(maxChars, 1200);
        AiConfigService.Snapshot config = configService.snapshot();
        if (config.apiKey().isBlank()) {
            return new AnswerOutcome(devAnswer(), List.of());
        }
        String user = "问题：" + question;
        if (ragContext != null && !ragContext.isBlank()) {
            user += "\n\n参考资料（来自我的知识库）：\n" + ragContext;
        }
        try {
            String content = chat(config.baseUrl(), config.apiKey(), config.answerModel(),
                    ANSWER_SYSTEM.formatted(limit), user, false, 512, 0.5);
            String answer = content == null ? "" : content.trim();
            if (answer.length() > limit * 2) {
                answer = answer.substring(0, limit * 2);
            }
            return new AnswerOutcome(answer, List.of());
        } catch (Exception e) {
            log.warn("生成参考回答失败，降级为提示语：{}", e.getMessage());
            return new AnswerOutcome(devAnswer(), List.of());
        }
    }

    public AsrOutcome transcribe(byte[] wav, int sampleRate) {
        int rate = sampleRate <= 0 ? 16000 : sampleRate;
        int durationMs = (int) Math.round(wav.length / (rate * 2.0) * 1000);
        AiConfigService.Snapshot config = configService.snapshot();
        if (config.apiKey().isBlank()) {
            return new AsrOutcome("", durationMs);
        }
        MultiValueMap<String, Object> form = new LinkedMultiValueMap<>();
        form.add("file", new ByteArrayResource(wav) {
            @Override
            public String getFilename() {
                return "audio.wav";
            }
        });
        form.add("model", config.asrModel());
        form.add("response_format", "json");
        try {
            JsonNode response = client(config.baseUrl()).post()
                    .uri("/audio/transcriptions")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + config.apiKey())
                    .contentType(MediaType.MULTIPART_FORM_DATA)
                    .body(form)
                    .retrieve()
                    .body(JsonNode.class);
            String text = response == null ? "" : response.path("text").asText("");
            return new AsrOutcome(text.trim(), durationMs);
        } catch (Exception e) {
            log.warn("语音转写失败：{}", e.getMessage());
            return new AsrOutcome("", durationMs);
        }
    }

    public List<List<Double>> embed(List<String> texts) {
        if (texts == null || texts.isEmpty()) {
            return List.of();
        }
        AiConfigService.Snapshot config = configService.snapshot();
        if (config.apiKey().isBlank()) {
            throw new AiUnavailableException("未配置模型密钥，无法生成向量");
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", config.embeddingModel());
        body.put("input", texts);
        JsonNode response = postJson(config, "/embeddings", body);
        List<List<Double>> vectors = new ArrayList<>();
        response.path("data").forEach(item -> {
            List<Double> vector = new ArrayList<>();
            item.path("embedding").forEach(value -> vector.add(value.asDouble()));
            vectors.add(vector);
        });
        if (vectors.size() != texts.size()) {
            throw new AiUnavailableException("向量返回数量不匹配");
        }
        return vectors;
    }

    /**
     * 通用对话，供报告生成等内部场景使用；失败直接抛 503，由调用方决定降级方式。
     */
    public String chat(String system, String user, boolean jsonMode, int maxTokens, double temperature, String model) {
        AiConfigService.Snapshot config = configService.snapshot();
        if (config.apiKey().isBlank()) {
            throw new AiUnavailableException("未配置模型密钥");
        }
        return chat(config.baseUrl(), config.apiKey(),
                model == null || model.isBlank() ? config.chatModel() : model,
                system, user, jsonMode, maxTokens, temperature);
    }

    // ---------- 内部实现 ----------

    private String chat(String baseUrl, String apiKey, String model, String system, String user,
                        boolean jsonMode, int maxTokens, double temperature) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("messages", List.of(
                Map.of("role", "system", "content", system),
                Map.of("role", "user", "content", user)));
        body.put("temperature", temperature);
        body.put("max_tokens", maxTokens);
        if (jsonMode) {
            body.put("response_format", Map.of("type", "json_object"));
        }
        try {
            JsonNode response = post(baseUrl, apiKey, "/chat/completions", body);
            return response.path("choices").path(0).path("message").path("content").asText("");
        } catch (RestClientResponseException e) {
            // 部分兼容网关不支持 response_format，去掉后重试一次
            if (jsonMode && e.getStatusCode().value() == HttpStatus.BAD_REQUEST.value()) {
                body.remove("response_format");
                JsonNode response = post(baseUrl, apiKey, "/chat/completions", body);
                return response.path("choices").path(0).path("message").path("content").asText("");
            }
            throw new AiUnavailableException("模型调用失败：" + e.getStatusCode().value(), e);
        }
    }

    private JsonNode postJson(AiConfigService.Snapshot config, String path, Object body) {
        return post(config.baseUrl(), config.apiKey(), path, body);
    }

    private JsonNode post(String baseUrl, String apiKey, String path, Object body) {
        try {
            JsonNode response = client(baseUrl).post()
                    .uri(path)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(mapper.writeValueAsString(body))
                    .retrieve()
                    .body(JsonNode.class);
            if (response == null) {
                throw new AiUnavailableException("模型返回为空");
            }
            return response;
        } catch (AiUnavailableException e) {
            throw e;
        } catch (RestClientResponseException e) {
            throw e;
        } catch (Exception e) {
            throw new AiUnavailableException("模型调用异常：" + e.getMessage(), e);
        }
    }

    private RestClient client(String baseUrl) {
        String root = baseUrl == null || baseUrl.isBlank() ? properties.baseUrl() : baseUrl.trim();
        if (root.endsWith("/")) {
            root = root.substring(0, root.length() - 1);
        }
        Duration timeout = properties.timeout();
        return RestClient.builder()
                .baseUrl(root)
                .requestFactory(new org.springframework.http.client.SimpleClientHttpRequestFactory() {{
                    setConnectTimeout((int) timeout.toMillis());
                    setReadTimeout((int) timeout.toMillis());
                }})
                .build();
    }

    static JudgeOutcome heuristicJudge(String transcript) {
        String last = lastLine(transcript);
        String normalized = last == null ? "" : last.trim();
        boolean question = !normalized.isEmpty() && (normalized.contains("?") || normalized.contains("？")
                || normalized.matches(".*(请|谈谈|讲讲|说说|聊聊|介绍|描述|举例|为什么|如何|怎么|什么|是否|能不能|可以|你觉得|你对|你如何).*"));
        return new JudgeOutcome(question, question ? normalized : "");
    }

    private static String lastLine(String transcript) {
        String[] lines = transcript.split("\\R");
        for (int i = lines.length - 1; i >= 0; i--) {
            String line = lines[i].trim();
            if (!line.isEmpty()) {
                int colon = Math.max(line.indexOf(':'), line.indexOf('：'));
                return colon >= 0 && colon + 1 < line.length() ? line.substring(colon + 1).trim() : line;
            }
        }
        return "";
    }

    private static String devAnswer() {
        return "（当前未配置模型密钥，以下为通用回答框架）建议按“背景 → 目标 → 做法 → 结果”组织：先给一句结论，再讲清关键取舍与量化结果。";
    }

    public record JudgeOutcome(boolean question, String questionText) {
    }

    public record AnswerOutcome(String answer, List<JsonNode> ragRefs) {
    }

    public record AsrOutcome(String text, int durationMs) {
    }

    public static class AiUnavailableException extends RuntimeException {
        public AiUnavailableException(String message) {
            super(message);
        }

        public AiUnavailableException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
