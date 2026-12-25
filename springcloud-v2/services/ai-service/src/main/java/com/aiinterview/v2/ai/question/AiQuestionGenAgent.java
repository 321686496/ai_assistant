package com.aiinterview.v2.ai.question;

import com.aiinterview.v2.ai.service.AiGateway;
import com.aiinterview.v2.ai.service.JsonExtract;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * AI 生题 Agent：JD 分析 + 简历 profile + 主题/数量/类型 → 题组 JSON。
 * 输出形状见计划③ Produces 第 6 节；失败返回 {generated:false, code, error} 由 Controller 转
 * ApiResponse.failure（HTTP 200 不抛 5xx）；无模型密钥或调用失败一律降级。
 *
 * 推理模型（如 glm-5.3-flash）单次输出 10 道带参考答案的长 JSON 容易超时或被截断，
 * 因此按小批次并行生成、单批失败可重试/容错打捞，并在部分批次失败时返回已生成的题目，
 * 避免整次生题因某一批失败而全部作废。
 */
@Service
public class AiQuestionGenAgent {

    private static final Logger log = LoggerFactory.getLogger(AiQuestionGenAgent.class);
    private static final String SYSTEM_PROMPT = loadPrompt("/skills/question-generation.md");
    private static final Set<String> VALID_TYPES =
            Set.of("CONCEPT", "CODING", "SYSTEM_DESIGN", "PROJECT", "BEHAVIOR");
    private static final Set<String> VALID_DIFFICULTIES = Set.of("EASY", "MEDIUM", "HARD");
    private static final Pattern THINK_BLOCK = Pattern.compile("(?s)<think>.*?</think>");
    static final int DEFAULT_COUNT = 5;
    static final int MAX_COUNT = 10;
    /** 每批题数：小批次输出稳定，推理模型思考后仍留足 JSON token 预算。 */
    static final int BATCH_SIZE = 3;
    static final int MAX_BATCH_RETRIES = 1;
    static final int TITLE_FALLBACK_LENGTH = 60;
    static final int TOPIC_MAX_CHARS = 120;
    static final int ERROR_PREVIEW_CHARS = 500;
    /** 未指定题型时按批次轮换出题角度，降低并行批次间的撞题概率。 */
    private static final String[] BATCH_ANGLES = {
            "语言基础与核心概念", "编码实现与手写算法", "并发、性能与系统设计", "项目实战与工程实践"
    };
    /**
     * 有界守护线程池：并行批次不会随请求量无限扩张。
     * corePoolSize 需 ≥ 满批批次数（10 题 → 4 批），否则任务会在队列中排队变成串行等待。
     */
    private static final ExecutorService BATCH_EXECUTOR = new ThreadPoolExecutor(
            4, 6, 60L, TimeUnit.SECONDS, new LinkedBlockingQueue<>(64),
            runnable -> {
                Thread thread = new Thread(runnable, "ai-question-gen");
                thread.setDaemon(true);
                return thread;
            }, new ThreadPoolExecutor.CallerRunsPolicy());

    private final AiGateway gateway;
    private final ObjectMapper mapper = new ObjectMapper();

    public AiQuestionGenAgent(AiGateway gateway) {
        this.gateway = gateway;
    }

    public JsonNode generate(String userId, String requestId, JsonNode positionAnalysis,
                             JsonNode resumeProfile, Integer count, List<String> types) {
        return generate(userId, requestId, positionAnalysis, resumeProfile, count, types, null);
    }

    /** topic 为用户指定的出题主题（如 Python、Spring Boot），优先级高于 JD/简历泛化方向。 */
    public JsonNode generate(String userId, String requestId, JsonNode positionAnalysis,
                             JsonNode resumeProfile, Integer count, List<String> types, String topic) {
        int limit = count == null || count <= 0 ? DEFAULT_COUNT : Math.min(count, MAX_COUNT);
        String rawTopic = topic == null ? "" : topic.trim();
        final String normalizedTopic = rawTopic.length() > TOPIC_MAX_CHARS
                ? rawTopic.substring(0, TOPIC_MAX_CHARS) : rawTopic;
        List<int[]> batches = splitBatches(limit);
        List<BatchOutcome> outcomes = new ArrayList<>();
        if (batches.size() == 1) {
            int[] batch = batches.get(0);
            outcomes.add(generateBatch(userId, requestId, positionAnalysis, resumeProfile,
                    batch[1], types, normalizedTopic, batch[0], 1, batches.size(), List.of()));
        } else {
            List<CompletableFuture<BatchOutcome>> futures = new ArrayList<>();
            for (int i = 0; i < batches.size(); i++) {
                int[] batch = batches.get(i);
                int offset = batch[0];
                int size = batch[1];
                int batchIndex = i + 1;
                futures.add(CompletableFuture.supplyAsync(() -> generateBatch(userId, requestId,
                        positionAnalysis, resumeProfile, size, types, normalizedTopic, offset,
                        batchIndex, batches.size(), List.of()), BATCH_EXECUTOR));
            }
            for (CompletableFuture<BatchOutcome> future : futures) {
                outcomes.add(future.join());
            }
        }

        ArrayNode questions = mapper.createArrayNode();
        Set<String> seenTitles = new HashSet<>();
        Set<String> seenContents = new HashSet<>();
        String failureCode = "AI_EMPTY_RESULT";
        String failureMessage = "模型未产出有效题目";
        boolean unavailable = false;
        for (BatchOutcome outcome : outcomes) {
            if (outcome.questions().isEmpty()) {
                if ("AI_UNAVAILABLE".equals(outcome.code())) {
                    unavailable = true;
                }
                failureCode = outcome.code();
                failureMessage = outcome.message();
                continue;
            }
            appendUnique(questions, outcome.questions(), limit, seenTitles, seenContents);
        }
        // 部分批次失败、单批产出不足或跨批次去重后不足期望题数时，额外补一批不重复的题（单次补齐，避免无限重试）
        if (!questions.isEmpty() && questions.size() < limit) {
            int missing = limit - questions.size();
            int fillSize = Math.min(missing, BATCH_SIZE);
            List<String> existingTitles = new ArrayList<>(questions.size());
            for (JsonNode question : questions) {
                existingTitles.add(question.path("title").asText(""));
            }
            log.info("AI 生题数量不足触发补齐 userId={} requestId={} got={} expected={} fill={}",
                    userId, requestId, questions.size(), limit, fillSize);
            BatchOutcome fill = generateBatch(userId, requestId, positionAnalysis, resumeProfile,
                    fillSize, types, normalizedTopic, questions.size(), 0, 1, existingTitles);
            appendUnique(questions, fill.questions(), limit, seenTitles, seenContents);
        }
        if (questions.isEmpty()) {
            return failure(unavailable ? "AI_UNAVAILABLE" : failureCode,
                    unavailable ? "AI 服务暂不可用，可稍后重试" : failureMessage);
        }
        if (questions.size() < limit) {
            log.warn("AI 生题部分批次成功 userId={} requestId={} got={} expected={}",
                    userId, requestId, questions.size(), limit);
        }
        ObjectNode ok = mapper.createObjectNode();
        ok.put("generated", true);
        ok.set("questions", questions);
        return ok;
    }

    /** 把 limit 拆成尽量均匀的批次：10 → 4+3+3，5 → 3+2。 */
    static List<int[]> splitBatches(int limit) {
        int batchCount = (limit + BATCH_SIZE - 1) / BATCH_SIZE;
        List<int[]> batches = new ArrayList<>(batchCount);
        int offset = 0;
        for (int i = 0; i < batchCount; i++) {
            int remainingBatches = batchCount - i;
            int size = (limit - offset + remainingBatches - 1) / remainingBatches;
            batches.add(new int[]{offset, size});
            offset += size;
        }
        return batches;
    }

    /** 合并题目：按标题与内容去重，最多保留 limit 道。 */
    private void appendUnique(ArrayNode target, List<JsonNode> candidates, int limit,
                              Set<String> seenTitles, Set<String> seenContents) {
        for (JsonNode question : candidates) {
            if (target.size() >= limit) {
                return;
            }
            String titleKey = normalizeTitle(question.path("title").asText(""));
            String contentKey = question.path("content").asText("").trim();
            boolean duplicate = (!titleKey.isEmpty() && !seenTitles.add(titleKey))
                    || (!contentKey.isEmpty() && !seenContents.add(contentKey));
            if (!duplicate) {
                target.add(question);
            }
        }
    }

    private BatchOutcome generateBatch(String userId, String requestId, JsonNode positionAnalysis,
                                       JsonNode resumeProfile, int size, List<String> types,
                                       String topic, int offset, int batchIndex, int totalBatches,
                                       List<String> excludeTitles) {
        BatchOutcome last = new BatchOutcome(List.of(), "AI_PARSE_FAILED", "模型未返回有效 JSON");
        for (int attempt = 0; attempt <= MAX_BATCH_RETRIES; attempt++) {
            boolean compact = attempt > 0;
            int maxTokens = batchMaxTokens(size, compact);
            double temperature = compact ? 0.2 : 0.4;
            try {
                String content = gateway.chat(SYSTEM_PROMPT,
                        buildUserMessage(positionAnalysis, resumeProfile, size, types,
                                topic, offset, batchIndex, totalBatches, compact, excludeTitles),
                        false, maxTokens, temperature, null);
                ParsedQuestions parsed = parseQuestions(content, size);
                if (!parsed.questions().isEmpty()) {
                    if (parsed.questions().size() < size) {
                        log.info("AI 生题批次产出不足 userId={} requestId={} batch={}/{} got={} want={}",
                                userId, requestId, offset, totalBatches, parsed.questions().size(), size);
                    }
                    return new BatchOutcome(parsed.questions(), null, null);
                }
                last = new BatchOutcome(List.of(), parsed.code(), parsed.message());
                log.warn("AI 生题批次解析失败 userId={} requestId={} batch={}/{} attempt={} code={} output={}",
                        userId, requestId, offset, totalBatches, attempt, parsed.code(), preview(content));
            } catch (AiGateway.AiUnavailableException e) {
                log.warn("AI 生题批次不可用 userId={} requestId={} batch={}/{} attempt={}: {}",
                        userId, requestId, offset, totalBatches, attempt, e.getMessage());
                last = new BatchOutcome(List.of(), "AI_UNAVAILABLE", e.getMessage());
                if (compact) {
                    return last;
                }
            } catch (Exception e) {
                log.warn("AI 生题批次失败 userId={} requestId={} batch={}/{} attempt={}: {}",
                        userId, requestId, offset, totalBatches, attempt, e.getMessage());
                last = new BatchOutcome(List.of(), "AI_GENERATION_FAILED", "题目生成失败，可稍后重试");
            }
        }
        return last;
    }

    private static int batchMaxTokens(int size, boolean compact) {
        return compact ? Math.min(3000, 1100 + size * 600)
                : Math.min(4000, 1400 + size * 800);
    }

    /** 解析单批输出：先按完整 JSON 提取，失败/截断时逐对象打捞完整题目。 */
    private ParsedQuestions parseQuestions(String content, int limit) {
        if (content == null || content.isBlank()) {
            return new ParsedQuestions(List.of(), "AI_PARSE_FAILED", "模型未返回有效 JSON");
        }
        String cleaned = THINK_BLOCK.matcher(content).replaceAll("").trim();
        String json = JsonExtract.extract(cleaned);
        if (json != null) {
            try {
                JsonNode raw = mapper.readTree(json);
                ArrayNode questions = normalize(raw.path("questions"), limit);
                if (!questions.isEmpty()) {
                    return new ParsedQuestions(toList(questions), null, null);
                }
                if (raw.path("questions").isArray()) {
                    return new ParsedQuestions(List.of(), "AI_EMPTY_RESULT", "模型未产出有效题目");
                }
            } catch (JsonProcessingException e) {
                log.debug("AI 生题 JSON 解析失败，尝试逐对象打捞: {}", e.getMessage());
            }
        }
        ArrayNode salvaged = salvageQuestions(cleaned, limit);
        return salvaged.isEmpty()
                ? new ParsedQuestions(List.of(), "AI_PARSE_FAILED", "模型未返回有效 JSON")
                : new ParsedQuestions(toList(salvaged), null, null);
    }

    /**
     * 打捞截断/夹杂废话输出里的完整题目对象：按括号深度扫描，逐个解析能通过 Jackson 校验
     * 且含 content 的 JSON 对象。无法修复的残尾对象直接丢弃，已完整的题目仍可正常入库。
     */
    ArrayNode salvageQuestions(String text, int limit) {
        ArrayNode result = mapper.createArrayNode();
        if (text == null || text.isBlank()) {
            return result;
        }
        boolean inString = false;
        boolean escaped = false;
        Deque<Integer> starts = new ArrayDeque<>();
        for (int i = 0; i < text.length() && result.size() < limit; i++) {
            char c = text.charAt(i);
            if (inString) {
                if (escaped) {
                    escaped = false;
                } else if (c == '\\') {
                    escaped = true;
                } else if (c == '"') {
                    inString = false;
                }
                continue;
            }
            if (c == '"') {
                inString = true;
                continue;
            }
            if (c == '{') {
                starts.push(i);
            } else if (c == '}' && !starts.isEmpty()) {
                int start = starts.pop();
                try {
                    JsonNode candidate = mapper.readTree(text.substring(start, i + 1));
                    if (candidate.isObject() && !candidate.path("content").asText("").isBlank()) {
                        result.add(candidate);
                    }
                } catch (JsonProcessingException ignored) {
                    // 跳过损坏对象，继续打捞后续题目
                }
            }
        }
        return normalize(result, limit);
    }

    /** 归一化：type/difficulty 非法宽容归一、title 缺失取 content 前缀、content 缺失丢题、截断到 limit。 */
    ArrayNode normalize(JsonNode rawQuestions, int limit) {
        ArrayNode result = mapper.createArrayNode();
        if (!rawQuestions.isArray()) {
            return result;
        }
        for (JsonNode item : rawQuestions) {
            if (result.size() >= limit) {
                break;
            }
            if (item == null || !item.isObject()) {
                continue;
            }
            String content = item.path("content").asText("");
            if (content.isBlank()) {
                continue;
            }
            String title = item.path("title").asText("");
            if (title.isBlank()) {
                title = content.length() > TITLE_FALLBACK_LENGTH
                        ? content.substring(0, TITLE_FALLBACK_LENGTH) : content;
            }
            ObjectNode question = mapper.createObjectNode();
            question.put("title", title.trim());
            question.put("content", content);
            question.put("type", normalizeEnum(item.path("type").asText(""), VALID_TYPES, "CONCEPT"));
            question.put("difficulty", normalizeEnum(item.path("difficulty").asText(""), VALID_DIFFICULTIES, "MEDIUM"));
            ArrayNode tags = question.putArray("tags");
            if (item.path("tags").isArray()) {
                item.path("tags").forEach(tag -> {
                    if (tag.isTextual() && !tag.asText().isBlank()) {
                        tags.add(tag.asText().trim());
                    }
                });
            }
            question.put("referenceAnswer", item.path("referenceAnswer").asText(""));
            result.add(question);
        }
        return result;
    }

    private String normalizeEnum(String value, Set<String> valid, String fallback) {
        String upper = value == null ? "" : value.trim().toUpperCase();
        return valid.contains(upper) ? upper : fallback;
    }

    /** 标题去空白与常见中英文标点后转小写，用于跨批次去重。 */
    private static String normalizeTitle(String title) {
        if (title == null) {
            return "";
        }
        return title.replaceAll("[\\s\\p{Punct}，。？！、：；（）【】《》「」“”‘’]", "")
                .toLowerCase();
    }

    private String buildUserMessage(JsonNode positionAnalysis, JsonNode resumeProfile, int count,
                                    List<String> types, String topic, int offset, int batchIndex,
                                    int totalBatches, boolean compact, List<String> excludeTitles) {
        StringBuilder user = new StringBuilder();
        if (!topic.isEmpty()) {
            user.append("出题主题（所有题目必须紧扣该主题）：").append(topic).append("\n");
        }
        user.append("请生成 ").append(count).append(" 道题目");
        if (totalBatches > 1) {
            user.append("（本批为第 ").append(offset + 1).append("~").append(offset + count)
                    .append(" 题，请与其他批次从不同角度出题，避免重复）");
        }
        user.append("。");
        if (types != null && !types.isEmpty()) {
            user.append("期望题型：").append(String.join("/", types)).append("。");
        } else if (totalBatches > 1) {
            user.append("本批侧重方向：").append(BATCH_ANGLES[(batchIndex - 1) % BATCH_ANGLES.length]).append("。");
        }
        if (excludeTitles != null && !excludeTitles.isEmpty()) {
            StringBuilder titles = new StringBuilder();
            int shown = 0;
            for (String existing : excludeTitles) {
                if (existing == null || existing.isBlank() || shown >= 15) {
                    continue;
                }
                if (shown > 0) {
                    titles.append("；");
                }
                titles.append(existing.length() > 40 ? existing.substring(0, 40) : existing);
                shown++;
            }
            if (shown > 0) {
                user.append("\n以下题目已存在，请勿重复出相同或相近的题目：").append(titles).append("。");
            }
        }
        if (positionAnalysis != null && !positionAnalysis.isNull() && positionAnalysis.isObject()) {
            user.append("\n目标职位 JD 分析：\n").append(positionAnalysis.toString());
        }
        if (resumeProfile != null && !resumeProfile.isNull() && resumeProfile.isObject()) {
            user.append("\n候选人简历档案：\n").append(resumeProfile.toString());
        }
        if (topic.isEmpty() && (positionAnalysis == null || positionAnalysis.isNull())
                && (resumeProfile == null || resumeProfile.isNull())) {
            user.append("\n未提供主题、职位与简历信息，请按常见求职方向出题。");
        }
        if (compact) {
            user.append("\n输出要求（最高优先级）：只输出一个 JSON 对象，以 {\"questions\":[ 开头、以 ]} 结尾；"
                    + "不要输出任何 Markdown 标题、解释、代码块围栏或 JSON 以外的文字；"
                    + "每题 content 与 referenceAnswer 各不超过 150 字，字符串内换行用 \\n 转义，确保 JSON 完整闭合。");
        } else {
            user.append("\n输出要求（最高优先级）：只输出一个 JSON 对象，以 {\"questions\":[ 开头、以 ]} 结尾；"
                    + "不要输出任何 Markdown 标题、解释、代码块围栏或 JSON 以外的文字；"
                    + "每题 content 与 referenceAnswer 控制在 200 字以内，字符串内换行用 \\n 转义。");
        }
        return user.toString();
    }

    private static String preview(String content) {
        if (content == null) {
            return "";
        }
        String flat = content.replace('\n', ' ').replace('\r', ' ').trim();
        return flat.length() > ERROR_PREVIEW_CHARS ? flat.substring(0, ERROR_PREVIEW_CHARS) : flat;
    }

    private static List<JsonNode> toList(ArrayNode array) {
        List<JsonNode> list = new ArrayList<>(array.size());
        array.forEach(list::add);
        return list;
    }

    static ObjectNode failure(String code, String message) {
        ObjectMapper nodeMapper = new ObjectMapper();
        ObjectNode node = nodeMapper.createObjectNode();
        node.put("generated", false);
        node.put("code", code);
        node.put("error", message);
        return node;
    }

    private static String loadPrompt(String location) {
        try (InputStream in = AiQuestionGenAgent.class.getResourceAsStream(location)) {
            if (in == null) {
                throw new IllegalStateException("缺少提示词文件：" + location);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalStateException("读取提示词失败：" + location, e);
        }
    }

    private record BatchOutcome(List<JsonNode> questions, String code, String message) {
    }

    private record ParsedQuestions(List<JsonNode> questions, String code, String message) {
    }
}
