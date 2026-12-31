package com.aiinterview.v2.report.service;

import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.common.feign.client.CareerInternalClient;
import com.aiinterview.v2.report.client.AiClient;
import com.aiinterview.v2.report.client.InterviewClient;
import com.aiinterview.v2.report.client.InterviewClient.AnswerPayload;
import com.aiinterview.v2.report.client.InterviewClient.Detail;
import com.aiinterview.v2.report.client.InterviewClient.InterviewPayload;
import com.aiinterview.v2.report.client.InterviewClient.ScenarioPayload;
import com.aiinterview.v2.report.client.InterviewClient.UtterancePayload;
import com.aiinterview.v2.report.client.KnowledgeClient;
import com.aiinterview.v2.report.client.KnowledgeClient.Hit;
import com.aiinterview.v2.report.client.KnowledgeClient.SearchCommand;
import com.aiinterview.v2.report.client.KnowledgeClient.SearchResponse;
import com.aiinterview.v2.report.client.QuotaClient;
import com.aiinterview.v2.report.client.QuotaClient.DebitCommand;
import com.aiinterview.v2.report.entity.Report;
import com.aiinterview.v2.report.messaging.ReportJob;
import com.aiinterview.v2.report.messaging.ReportQueuePublisher;
import com.aiinterview.v2.report.repository.ReportRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import feign.FeignException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * 报告生成主流程：扣复盘次数 → 拉取转写 → 检索知识库 → LLM 严格 JSON 评分 → 落库；任一步失败按幂等键返还额度。
 */
@Service
public class ReportService {

    private static final Logger log = LoggerFactory.getLogger(ReportService.class);

    static final String EVALUATION_SYSTEM = """
            你是资深技术面试评估专家。基于整场面试转写与知识库资料，客观、严格、可落地地评估候选人表现。
            原则：
            - 评分必须有依据；错误点必须引用转写原句
            - 改进建议要具体可执行，禁止"多练习""增强自信"这类空话
            - 知识库代表用户认可的回答策略，候选人回答若未采用其中要点，应在"知识库契合"维度扣分并在理想回答中体现
            - 转写中说话人可能标注为 interviewer(面试官)/me(候选人)/unknown；"me"的发言是候选人的回答，其余是面试官的话

            只输出一个 JSON 对象，结构如下（不要输出任何其他文本）：
            {
              "total_score": 0-100整数,
              "dimensions": [
                {"name": "内容准确性", "score": 0, "max": 30, "comment": ""},
                {"name": "结构与逻辑", "score": 0, "max": 25, "comment": ""},
                {"name": "技术深度", "score": 0, "max": 20, "comment": ""},
                {"name": "表达与流畅", "score": 0, "max": 15, "comment": ""},
                {"name": "知识库契合", "score": 0, "max": 10, "comment": "是否采用了知识库推荐的要点"}
              ],
              "strengths": ["做得好的点，最多5条"],
              "improvements": ["可执行的改进动作，最多5条"],
              "errors": [{"quote": "转写原句", "problem": "错在哪", "correction": "应该怎么说"}],
              "ideal_answers": [{"question": "面试官的问题", "ideal_answer": "理想回答(200字内)", "kb_refs": ["来源n"]}]
            }
            ideal_answers 最多 5 条，只挑最有价值的问题；知识库有对应内容时以其为准并在 kb_refs 标注【来源n】。""";

    static final String EVALUATION_USER_TMPL = """
            面试岗位/类型：%s

            整场转写：
            %s

            【参考资料】（用户知识库检索片段，标号即来源）：
            %s

            请输出评估 JSON。""";

    /** JD 命中分析专用提示词（有关联申请且 JD 分析含要求点时的第二次 AI 调用；失败缺省不影响主报告）。 */
    static final String JD_HITS_SYSTEM = """
            你是资深技术面试评估专家。基于整场面试转写，逐条判断候选人对目标职位 JD 要求点的命中情况。
            原则：
            - 只依据转写内容判断；转写中没有相关表现的要求点判为未命中，禁止编造依据
            - score 为 0-100 整数，≥60 视为命中（hit=true）；comment 必须引用转写中的原句或时间点，未命中时说明缺失的表现
            - 顺序与输入要求点一致，逐条覆盖，不增不减

            只输出一个 JSON 对象，结构如下（不要输出任何其他文本）：
            {
              "jd_hits": [
                {"requirement": "JD 要求点原句", "hit": true, "score": 80, "comment": "依据（引用转写原句或时间点）"}
              ]
            }""";

    private static final int RAG_MAX_CHARS = 6000;

    private final ReportRepository reports;
    private final InterviewClient interviewClient;
    private final AiClient aiClient;
    private final KnowledgeClient knowledgeClient;
    private final QuotaClient quotaClient;
    private final CareerInternalClient careerClient;
    private final ObjectProvider<ReportQueuePublisher> publisherProvider;
    private final ObjectMapper objectMapper;
    private final boolean mqEnabled;
    private final int maxTranscriptChars;
    private final int ragTopK;
    private final String reportModel;

    public ReportService(ReportRepository reports, InterviewClient interviewClient, AiClient aiClient,
                         KnowledgeClient knowledgeClient, QuotaClient quotaClient,
                         CareerInternalClient careerClient,
                         ObjectProvider<ReportQueuePublisher> publisherProvider, ObjectMapper objectMapper,
                         @Value("${ai.mq.enabled:false}") boolean mqEnabled,
                         @Value("${ai.report.max-transcript-chars:20000}") int maxTranscriptChars,
                         @Value("${ai.report.rag-top-k:4}") int ragTopK,
                         @Value("${ai.report.model:}") String reportModel) {
        this.reports = reports;
        this.interviewClient = interviewClient;
        this.aiClient = aiClient;
        this.knowledgeClient = knowledgeClient;
        this.quotaClient = quotaClient;
        this.careerClient = careerClient;
        this.publisherProvider = publisherProvider;
        this.objectMapper = objectMapper;
        this.mqEnabled = mqEnabled;
        this.maxTranscriptChars = maxTranscriptChars;
        this.ragTopK = ragTopK;
        this.reportModel = reportModel;
    }

    public ReportView get(String interviewId) {
        return reports.findById(interviewId).map(this::toView).orElse(null);
    }

    public void assertOwner(String interviewId, String userId) {
        reports.findById(interviewId).ifPresent(report -> {
            if (!report.getUserId().equals(userId)) {
                throw BusinessException.forbidden("无权访问该报告");
            }
        });
    }

    public void delete(String interviewId) {
        reports.deleteById(interviewId);
    }

    public Map<String, Long> stats() {
        return Map.of("ready", reports.countByStatus(Report.READY),
                "pending", reports.countByStatus(Report.PENDING),
                "failed", reports.countByStatus(Report.FAILED));
    }

    public List<String> existsReady(Collection<String> interviewIds) {
        if (interviewIds == null || interviewIds.isEmpty()) {
            return List.of();
        }
        return reports.findByInterviewIdInAndStatus(interviewIds, Report.READY).stream()
                .map(Report::getInterviewId).toList();
    }

    /**
     * 对外入口：force=false 的自动生成可走 MQ；手动重生成始终同步返回结果。
     */
    public ReportView generate(String userId, String interviewId, boolean force) {
        Report existing = reports.findById(interviewId).orElse(null);
        if (!force && existing != null && Report.READY.equals(existing.getStatus())) {
            return toView(existing);
        }
        ReportQueuePublisher publisher = publisherProvider.getIfAvailable();
        if (!force && mqEnabled && publisher != null) {
            Report pending = existing == null ? Report.pending(interviewId, userId) : existing;
            pending.markPending();
            reports.save(pending);
            try {
                publisher.publish(new ReportJob(userId, interviewId));
                return toView(pending);
            } catch (Exception e) {
                log.warn("报告队列不可用，回退同步生成 interviewId={}: {}", interviewId, e.getMessage());
            }
        }
        return generateSync(userId, interviewId, force);
    }

    public ReportView generateSync(String userId, String interviewId, boolean force) {
        Report report = reports.findById(interviewId).orElseGet(() -> Report.pending(interviewId, userId));
        report.markPending();
        reports.save(report);

        String debitOperation = force
                ? "report:regen:" + interviewId + ":" + System.currentTimeMillis()
                : "report:" + interviewId;
        debit(userId, debitOperation);

        try {
            Detail detail = fetchDetail(interviewId);
            InterviewPayload interview = detail.interview();
            if (interview != null && interview.status() != null && !"FINISHED".equals(interview.status())) {
                throw BusinessException.badRequest("INTERVIEW_NOT_FINISHED", "面试尚未结束，无法生成复盘");
            }
            List<UtterancePayload> utterances = detail.utterances() == null ? List.of() : detail.utterances();
            if (utterances.isEmpty()) {
                throw BusinessException.badRequest("EMPTY_TRANSCRIPT", "本场面试没有转写内容，无法生成报告");
            }

            String transcript = formatTranscript(utterances);
            List<String> questions = collectQuestions(detail.answers(), utterances);
            RagResult rag = retrieve(userId, questions);

            String position = interview != null && interview.title() != null && !interview.title().isBlank()
                    ? interview.title() : "通用技术面试";
            String scenarioBlock = "";
            if (interview != null && interview.scenarioId() != null && !interview.scenarioId().isBlank()) {
                ScenarioPayload scenario = fetchScenario(interview.scenarioId());
                if (scenario != null) {
                    position = (scenario.title() == null ? position : scenario.title()) + "（模拟面试）";
                    scenarioBlock = scenarioBlock(scenario.questions());
                }
            }

            String ragContext = scenarioBlock + (rag.context().isBlank() ? "（无）" : rag.context());
            String userPrompt = EVALUATION_USER_TMPL.formatted(position, transcript, ragContext);
            String raw = chat(EVALUATION_SYSTEM, userPrompt);

            JsonNode data = ReportJson.extract(objectMapper, raw);
            applyEnhancement(userId, interview, detail.sources(), transcript, data);
            int totalScore = data.path("total_score").asInt(0);
            report.markReady(totalScore, objectMapper.writeValueAsString(data),
                    reportModel == null || reportModel.isBlank() ? "default" : reportModel);
            reports.save(report);
            return toView(report);
        } catch (BusinessException e) {
            fail(report, userId, e.getMessage());
            throw e;
        } catch (Exception e) {
            log.error("报告生成失败 interviewId={}", interviewId, e);
            fail(report, userId, "报告生成失败：" + e.getMessage());
            throw new BusinessException(503, "REPORT_FAILED", "报告生成失败，请稍后重试");
        }
    }

    private Detail fetchDetail(String interviewId) {
        try {
            var response = interviewClient.detail(interviewId);
            if (response == null || !response.success() || response.data() == null) {
                throw BusinessException.notFound("INTERVIEW_NOT_FOUND", "面试不存在");
            }
            return response.data();
        } catch (FeignException e) {
            if (e.status() == 404) {
                throw BusinessException.notFound("INTERVIEW_NOT_FOUND", "面试不存在");
            }
            throw new BusinessException(503, "INTERVIEW_SERVICE_UNAVAILABLE", "面试服务暂不可用");
        }
    }

    private ScenarioPayload fetchScenario(String scenarioId) {
        try {
            var response = interviewClient.scenario(scenarioId);
            return response == null || !response.success() ? null : response.data();
        } catch (Exception e) {
            log.debug("场景读取失败 scenarioId={}: {}", scenarioId, e.getMessage());
            return null;
        }
    }

    private String chat(String system, String userPrompt) {
        try {
            var response = aiClient.chat(new AiClient.ChatCommand(system, userPrompt, true,
                    4096, 0.2, reportModel == null || reportModel.isBlank() ? null : reportModel));
            if (response == null || !response.success() || response.data() == null
                    || response.data().content() == null || response.data().content().isBlank()) {
                throw new BusinessException(503, "AI_UNAVAILABLE", "AI 服务未返回有效内容");
            }
            return response.data().content();
        } catch (FeignException e) {
            throw new BusinessException(503, "AI_UNAVAILABLE", "AI 服务暂不可用（" + e.status() + "）");
        }
    }

    /**
     * 追加可选增强段（jdHits/sources）：任一步失败仅缺省，不影响主报告（向后兼容）。
     * jdHits：面试关联申请时经 career-service 取 JD 分析 → 第二次 AI 调用生成命中分析；
     * sources：interview metadata 的题目来源透传为展示文案数组（不依赖 AI）。
     */
    private void applyEnhancement(String userId, InterviewPayload interview,
                                  List<Map<String, Object>> metadataSources, String transcript, JsonNode data) {
        String applicationId = interview == null ? null : interview.applicationId();
        try {
            JsonNode jdHits = null;
            if (applicationId != null && !applicationId.isBlank()) {
                JsonNode analysis = fetchJdAnalysis(applicationId, userId);
                List<String> requirements = JdEnhancement.extractRequirements(analysis);
                if (!requirements.isEmpty()) {
                    jdHits = generateJdHits(requirements, transcript);
                }
            }
            JdEnhancement.mergeEnhancement(objectMapper, data, jdHits,
                    JdEnhancement.formatSources(metadataSources));
        } catch (Exception e) {
            log.debug("报告增强段生成失败（缺省不影响主报告）interviewId={}: {}",
                    interview == null ? "" : interview.id(), e.getMessage());
        }
    }

    /** 关联申请的职位 JD 分析节点；申请不存在/无职位/未解析/career 不可用一律返回 null。 */
    private JsonNode fetchJdAnalysis(String applicationId, String userId) {
        try {
            var response = careerClient.applicationStatus(applicationId, userId);
            if (response == null || !response.success() || response.data() == null
                    || response.data().position() == null) {
                return null;
            }
            return response.data().position().analysis();
        } catch (Exception e) {
            log.debug("JD 分析读取失败 applicationId={}: {}", applicationId, e.getMessage());
            return null;
        }
    }

    /** 第二次 AI 调用生成命中分析并规整；AI 不可用或输出不可解析返回 null（缺省）。 */
    private JsonNode generateJdHits(List<String> requirements, String transcript) {
        try {
            String raw = chat(JD_HITS_SYSTEM, JdEnhancement.buildHitsUserPrompt(requirements, transcript));
            return JdEnhancement.normalizeHits(objectMapper, ReportJson.extract(objectMapper, raw));
        } catch (Exception e) {
            log.debug("JD 命中分析生成失败（报告保持缺省）: {}", e.getMessage());
            return null;
        }
    }

    private void debit(String userId, String operationId) {
        try {
            var response = quotaClient.debit(userId,
                    new DebitCommand(operationId, 0, 1, "生成复盘报告"));
            if (response == null || !response.success()) {
                throw BusinessException.paymentRequired("INSUFFICIENT_CREDITS", "复盘分析次数不足");
            }
        } catch (FeignException e) {
            if (e.status() == 402) {
                throw BusinessException.paymentRequired("INSUFFICIENT_CREDITS", "复盘分析次数不足，请升级会员或购买次数");
            }
            throw new BusinessException(503, "USER_SERVICE_UNAVAILABLE", "额度服务暂不可用");
        }
    }

    private void fail(Report report, String userId, String message) {
        report.markFailed(message);
        reports.save(report);
        try {
            quotaClient.refund(userId, new DebitCommand("report-refund:" + UUID.randomUUID(), 0, 1,
                    "报告失败返还"));
        } catch (Exception e) {
            log.warn("报告失败返还额度异常 userId={}: {}", userId, e.getMessage());
        }
    }

    private RagResult retrieve(String userId, List<String> questions) {
        if (questions.isEmpty()) {
            return new RagResult("", 0);
        }
        List<String> parts = new ArrayList<>();
        int index = 0;
        int chars = 0;
        for (String question : questions) {
            try {
                var response = knowledgeClient.search(new SearchCommand(userId, question, ragTopK));
                if (response == null || !response.success() || response.data() == null
                        || response.data().hits() == null) {
                    continue;
                }
                for (Hit hit : response.data().hits()) {
                    if (hit.content() == null || hit.content().isBlank()) {
                        continue;
                    }
                    index++;
                    String document = hit.documentName() == null || hit.documentName().isBlank()
                            ? "未知文档" : hit.documentName();
                    String heading = hit.heading() == null ? "" : hit.heading();
                    String part = "【来源" + index + "：" + document + "】" + heading + "\n" + hit.content();
                    parts.add(part);
                    chars += part.length();
                    if (chars >= RAG_MAX_CHARS) {
                        break;
                    }
                }
            } catch (Exception e) {
                log.debug("知识库检索失败 question={}: {}", question, e.getMessage());
            }
            if (chars >= RAG_MAX_CHARS) {
                break;
            }
        }
        return new RagResult(String.join("\n\n", parts), index);
    }

    static String formatTranscript(List<UtterancePayload> utterances, int maxChars) {
        StringBuilder builder = new StringBuilder();
        for (UtterancePayload utterance : utterances) {
            int totalSeconds = Math.max(0, utterance.startMs()) / 1000;
            String speaker = switch (utterance.speaker() == null ? "" : utterance.speaker()) {
                case "interviewer" -> "面试官";
                case "me" -> "我";
                case "unknown" -> "?";
                default -> utterance.speaker();
            };
            builder.append(String.format(Locale.ROOT, "[%02d:%02d][%s] %s%n",
                    totalSeconds / 60, totalSeconds % 60, speaker, utterance.text()));
            if (builder.length() >= maxChars) {
                builder.append("……（转写过长，已截断）");
                break;
            }
        }
        return builder.toString();
    }

    private String formatTranscript(List<UtterancePayload> utterances) {
        return formatTranscript(utterances, maxTranscriptChars);
    }

    static List<String> collectQuestions(List<AnswerPayload> answers, List<UtterancePayload> utterances) {
        LinkedHashSet<String> questions = new LinkedHashSet<>();
        if (answers != null) {
            for (AnswerPayload answer : answers) {
                if (answer.questionText() != null && !answer.questionText().isBlank()) {
                    questions.add(answer.questionText().trim());
                }
            }
        }
        if (utterances != null) {
            for (UtterancePayload utterance : utterances) {
                if ("interviewer".equals(utterance.speaker()) && utterance.text() != null
                        && !utterance.text().isBlank()) {
                    questions.add(utterance.text().trim());
                }
            }
        }
        return questions.stream().limit(8).toList();
    }

    private static String scenarioBlock(List<Map<String, Object>> questions) {
        if (questions == null || questions.isEmpty()) {
            return "";
        }
        StringBuilder builder = new StringBuilder("【本场为模拟面试，固定题目与评分参考要点】\n");
        int index = 0;
        for (Map<String, Object> question : questions) {
            index++;
            Object text = question.get("q");
            Object guide = question.get("guide");
            builder.append("- 题").append(index).append("：").append(text == null ? "" : text).append('\n');
            builder.append("  评分参考要点：").append(guide == null || guide.toString().isBlank() ? "（无）" :
                    guide).append('\n');
        }
        return builder.append('\n').toString();
    }

    private ReportView toView(Report report) {
        JsonNode data = null;
        if (report.getReportJson() != null && !report.getReportJson().isBlank()) {
            try {
                data = objectMapper.readTree(report.getReportJson());
            } catch (Exception e) {
                log.warn("报告 JSON 解析失败 interviewId={}: {}", report.getInterviewId(), e.getMessage());
            }
        }
        return new ReportView(report.getStatus(), report.getTotalScore(), data, report.getError(),
                report.getCreatedAt());
    }

    private record RagResult(String context, int sources) {
    }

    public record ReportView(String status, Integer totalScore, JsonNode report, String error, Instant createdAt) {
    }
}
