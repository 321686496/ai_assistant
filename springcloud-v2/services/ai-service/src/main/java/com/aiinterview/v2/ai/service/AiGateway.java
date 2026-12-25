package com.aiinterview.v2.ai.service;

import com.aiinterview.v2.ai.config.AiProperties;
import com.aiinterview.v2.ai.service.AiConfigGroupService.ModelConfig;
import com.aiinterview.v2.ai.service.AiConfigGroupService.ModelRole;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.chat.response.PartialThinking;
import dev.langchain4j.model.chat.response.StreamingChatResponseHandler;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.openai.OpenAiChatModel;
import dev.langchain4j.model.openai.OpenAiEmbeddingModel;
import dev.langchain4j.model.openai.OpenAiStreamingChatModel;
import dev.langchain4j.model.output.Response;
import dev.langchain4j.data.embedding.Embedding;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;

/**
 * 基于 LangChain4j 的模型调用网关（OpenAI 协议兼容），并在未配置密钥/调用失败时提供可用的降级策略。
 * ASR 语音转写 LangChain4j 未覆盖，仍走 RestClient multipart。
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

    private final AiConfigGroupService configService;
    private final AiProperties properties;
    private final ObjectMapper mapper = new ObjectMapper();
    /** 按 baseUrl|apiKey|model|maxTokens|temperature 缓存 LangChain4j 模型实例 */
    private final ConcurrentHashMap<String, OpenAiChatModel> chatModels = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, OpenAiStreamingChatModel> streamingChatModels = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, OpenAiEmbeddingModel> embeddingModels = new ConcurrentHashMap<>();

    public AiGateway(AiConfigGroupService configService, AiProperties properties) {
        this.configService = configService;
        this.properties = properties;
    }

    // ---------- 对外能力 ----------

    public JudgeOutcome judge(String transcript) {
        if (transcript == null || transcript.isBlank()) {
            return new JudgeOutcome(false, "");
        }
        ModelConfig config = configService.modelConfig(ModelRole.judge);
        if (config.apiKey().isBlank()) {
            return heuristicJudge(transcript);
        }
        try {
            String content = chat(config.baseUrl(), config.apiKey(), config.model(),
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
        ModelConfig config = configService.modelConfig(ModelRole.answer);
        if (config.apiKey().isBlank()) {
            return new AnswerOutcome(devAnswer(), List.of());
        }
        String user = "问题：" + question;
        if (ragContext != null && !ragContext.isBlank()) {
            user += "\n\n参考资料（来自我的知识库）：\n" + ragContext;
        }
        try {
            String content = chat(config.baseUrl(), config.apiKey(), config.model(),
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
        ModelConfig config = configService.modelConfig(ModelRole.asr);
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
        form.add("model", config.model());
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
        ModelConfig config = configService.modelConfig(ModelRole.embedding);
        if (config.apiKey().isBlank()) {
            throw new AiUnavailableException("未配置模型密钥，无法生成向量");
        }
        try {
            Response<List<Embedding>> response = embeddingModel(config.baseUrl(), config.apiKey(),
                    config.model()).embedAll(texts.stream().map(TextSegment::from).toList());
            List<Embedding> embeddings = response == null ? null : response.content();
            if (embeddings == null || embeddings.size() != texts.size()) {
                throw new AiUnavailableException("向量返回数量不匹配");
            }
            List<List<Double>> vectors = new ArrayList<>(embeddings.size());
            for (Embedding embedding : embeddings) {
                float[] raw = embedding.vector();
                List<Double> vector = new ArrayList<>(raw.length);
                for (float value : raw) {
                    vector.add((double) value);
                }
                vectors.add(vector);
            }
            return vectors;
        } catch (AiUnavailableException e) {
            throw e;
        } catch (Exception e) {
            throw new AiUnavailableException("向量调用异常：" + e.getMessage(), e);
        }
    }

    /**
     * 通用对话，供报告生成等内部场景使用；失败直接抛 503，由调用方决定降级方式。
     */
    public String chat(String system, String user, boolean jsonMode, int maxTokens, double temperature, String model) {
        boolean hasModelOverride = model != null && !model.isBlank();
        ModelConfig config = hasModelOverride ? configService.sharedChatConfig() : configService.modelConfig(ModelRole.chat);
        if (config.apiKey().isBlank()) {
            throw new AiUnavailableException("未配置模型密钥");
        }
        return chat(config.baseUrl(), config.apiKey(), hasModelOverride ? model : config.model(),
                system, user, jsonMode, maxTokens, temperature);
    }

    public PreparationModel preparationModel() {
        ModelConfig config = configService.modelConfig(ModelRole.chat);
        if (config.apiKey().isBlank()) {
            throw new AiUnavailableException("未配置模型密钥");
        }
        OpenAiChatModel model = chatModel(config.baseUrl(), config.apiKey(), config.model(),
                1800, 0.3);
        return (messages, tools) -> {
            try {
                return model.chat(ChatRequest.builder()
                        .messages(messages)
                        .toolSpecifications(tools)
                        .build());
            } catch (Exception e) {
                throw new AiUnavailableException("模型调用失败：" + e.getMessage(), e);
            }
        };
    }

    /**
     * 原生工具调用（全局智能体）：与 preparationModel 共用 chat role 配置与模型缓存，
     * 失败抛 AiUnavailableException 由调用方按协议降级/兜底处理。
     */
    public dev.langchain4j.data.message.AiMessage chatWithTools(List<ChatMessage> messages,
                                                                List<ToolSpecification> tools) {
        ModelConfig config = configService.modelConfig(ModelRole.chat);
        if (config.apiKey().isBlank()) {
            throw new AiUnavailableException("未配置模型密钥");
        }
        OpenAiChatModel model = chatModel(config.baseUrl(), config.apiKey(), config.model(),
                1800, 0.3);
        try {
            return model.chat(ChatRequest.builder()
                    .messages(messages)
                    .toolSpecifications(tools)
                    .build())
                    .aiMessage();
        } catch (Exception e) {
            throw new AiUnavailableException("模型调用失败：" + e.getMessage(), e);
        }
    }

    /**
     * 流式原生工具调用（全局智能体放大对话）：文本增量走 onDelta，推理模型的思考增量走 onThinking；
     * 返回值与 chatWithTools 一致（最终 AiMessage，可能携带工具调用请求）。
     */
    public dev.langchain4j.data.message.AiMessage chatWithToolsStream(List<ChatMessage> messages,
                                                                      List<ToolSpecification> tools,
                                                                      Consumer<String> onDelta,
                                                                      Consumer<String> onThinking) {
        ModelConfig config = configService.modelConfig(ModelRole.chat);
        if (config.apiKey().isBlank()) {
            throw new AiUnavailableException("未配置模型密钥");
        }
        OpenAiStreamingChatModel model = streamingChatModel(config.baseUrl(), config.apiKey(),
                config.model(), 1800, 0.3);
        ChatResponse response = streamChat(model, ChatRequest.builder()
                .messages(messages)
                .toolSpecifications(tools)
                .build(), onDelta, onThinking);
        return response == null || response.aiMessage() == null ? null : response.aiMessage();
    }

    /**
     * 流式通用对话（提示词协议降级链路使用）：增量文本走 onDelta，思考增量走 onThinking，返回完整文本。
     */
    public String chatStream(String system, String user, int maxTokens, double temperature, String model,
                             Consumer<String> onDelta, Consumer<String> onThinking) {
        boolean hasModelOverride = model != null && !model.isBlank();
        ModelConfig config = hasModelOverride ? configService.sharedChatConfig() : configService.modelConfig(ModelRole.chat);
        if (config.apiKey().isBlank()) {
            throw new AiUnavailableException("未配置模型密钥");
        }
        OpenAiStreamingChatModel streamingModel = streamingChatModel(config.baseUrl(), config.apiKey(),
                hasModelOverride ? model : config.model(), maxTokens, temperature);
        ChatResponse response = streamChat(streamingModel, ChatRequest.builder()
                .messages(List.of(
                        SystemMessage.from(system == null ? "" : system),
                        UserMessage.from(user == null ? "" : user)))
                .build(), onDelta, onThinking);
        String content = response == null || response.aiMessage() == null ? null : response.aiMessage().text();
        return content == null ? "" : content;
    }

    /** 发起一次流式对话并等待结束；增量回调来自 HTTP 客户端线程，最终结果通过 CompletableFuture 交回调用线程。 */
    private ChatResponse streamChat(OpenAiStreamingChatModel model, ChatRequest request,
                                    Consumer<String> onDelta, Consumer<String> onThinking) {
        CompletableFuture<ChatResponse> future = new CompletableFuture<>();
        try {
            model.chat(request, new StreamingChatResponseHandler() {
                @Override
                public void onPartialResponse(String partialResponse) {
                    if (partialResponse != null && !partialResponse.isEmpty() && onDelta != null) {
                        onDelta.accept(partialResponse);
                    }
                }

                @Override
                public void onPartialThinking(PartialThinking partialThinking) {
                    if (partialThinking != null && partialThinking.text() != null
                            && !partialThinking.text().isEmpty() && onThinking != null) {
                        onThinking.accept(partialThinking.text());
                    }
                }

                @Override
                public void onCompleteResponse(ChatResponse response) {
                    future.complete(response);
                }

                @Override
                public void onError(Throwable error) {
                    future.completeExceptionally(error);
                }
            });
        } catch (Exception e) {
            throw new AiUnavailableException("模型调用失败：" + e.getMessage(), e);
        }
        long timeoutMs = (properties.timeout() == null ? 60_000L : properties.timeout().toMillis()) + 15_000L;
        try {
            return future.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            future.cancel(true);
            throw new AiUnavailableException("模型流式调用超时");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            future.cancel(true);
            throw new AiUnavailableException("模型流式调用被中断");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            throw new AiUnavailableException("模型调用失败：" + cause.getMessage(), cause);
        }
    }

    @FunctionalInterface
    public interface PreparationModel {
        ChatResponse chat(List<ChatMessage> messages, List<ToolSpecification> tools);
    }

    // ---------- 内部实现 ----------

    private String chat(String baseUrl, String apiKey, String model, String system, String user,
                        boolean jsonMode, int maxTokens, double temperature) {
        String content = chatOnce(baseUrl, apiKey, model, system, user, maxTokens, temperature);
        // 推理模型偶发返回空内容或被截断的非 JSON 文本（不抛异常），重试一次由提示词约束 JSON 输出。
        if (jsonMode && JsonExtract.extract(content) == null) {
            return chatOnce(baseUrl, apiKey, model, system, user, maxTokens, temperature);
        }
        return content;
    }

    private String chatOnce(String baseUrl, String apiKey, String model, String system, String user,
                            int maxTokens, double temperature) {
        OpenAiChatModel chatModel = chatModel(baseUrl, apiKey, model, maxTokens, temperature);
        try {
            String content = chatModel.chat(List.of(
                            SystemMessage.from(system == null ? "" : system),
                            UserMessage.from(user == null ? "" : user)))
                    .aiMessage().text();
            return content == null ? "" : content;
        } catch (Exception e) {
            throw new AiUnavailableException("模型调用失败：" + e.getMessage(), e);
        }
    }

    /**
     * 统一不设置 response_format=json_object：
     * 部分 OpenAI 兼容网关 + 推理模型（如 hapiopen.cc / glm-5.3-flash）在该模式下会超时、
     * 返回空内容或输出非 JSON，导致批改/生题等需要结构化输出的功能整体失败。
     * 所有 JSON 提示词均已明确要求「只输出一个 JSON 对象」，配合 JsonExtract 提取即可，
     * 普通文本模式已被实测能稳定产出合法 JSON。
     */
    private OpenAiChatModel chatModel(String baseUrl, String apiKey, String model,
                                      int maxTokens, double temperature) {
        String key = normalize(baseUrl) + "|" + apiKey + "|" + model + "|"
                + maxTokens + "|" + temperature;
        return chatModels.computeIfAbsent(key, ignored -> OpenAiChatModel.builder()
                .baseUrl(normalize(baseUrl))
                .apiKey(apiKey)
                .modelName(model)
                .temperature(temperature)
                .maxTokens(maxTokens)
                .returnThinking(true)
                // 上游推理模型偶发超时，LangChain4j 默认 2 次重试会把单次等待放大到 3×timeout
                // （生题/批改等长输出场景直接拖垮请求），交由调用方按业务语义做有限次重试。
                .maxRetries(0)
                .timeout(properties.timeout())
                .build());
    }

    private OpenAiStreamingChatModel streamingChatModel(String baseUrl, String apiKey, String model,
                                                        int maxTokens, double temperature) {
        String key = normalize(baseUrl) + "|" + apiKey + "|" + model + "|" + maxTokens + "|" + temperature;
        return streamingChatModels.computeIfAbsent(key, ignored -> OpenAiStreamingChatModel.builder()
                .baseUrl(normalize(baseUrl))
                .apiKey(apiKey)
                .modelName(model)
                .temperature(temperature)
                .maxTokens(maxTokens)
                .returnThinking(true)
                .timeout(properties.timeout())
                .build());
    }

    private OpenAiEmbeddingModel embeddingModel(String baseUrl, String apiKey, String model) {
        String key = normalize(baseUrl) + "|" + apiKey + "|" + model;
        return embeddingModels.computeIfAbsent(key, ignored -> OpenAiEmbeddingModel.builder()
                .baseUrl(normalize(baseUrl))
                .apiKey(apiKey)
                .modelName(model)
                .timeout(properties.timeout())
                .build());
    }

    private static String normalize(String baseUrl) {
        String root = baseUrl == null || baseUrl.isBlank() ? "https://api.openai.com/v1" : baseUrl.trim();
        return root.endsWith("/") ? root.substring(0, root.length() - 1) : root;
    }

    private RestClient client(String baseUrl) {
        Duration timeout = properties.timeout();
        return RestClient.builder()
                .baseUrl(normalize(baseUrl))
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
