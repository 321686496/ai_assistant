package com.aiinterview.v2.ai.assistant;

import com.aiinterview.v2.ai.career.RoundBriefingAgent;
import com.aiinterview.v2.ai.assistant.entity.AssistantPendingAction;
import com.aiinterview.v2.common.api.ApiError;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.feign.client.AiCareerClient;
import com.aiinterview.v2.common.feign.client.CareerInternalClient;
import com.aiinterview.v2.common.feign.client.InterviewInternalClient;
import com.aiinterview.v2.common.feign.client.QuestionInternalClient;
import com.aiinterview.v2.common.security.SecurityHeaders;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.model.chat.request.json.JsonArraySchema;
import dev.langchain4j.model.chat.request.json.JsonObjectSchema;
import dev.langchain4j.model.chat.request.json.JsonStringSchema;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 智能体工具注册表：8 个工具的定义与执行（合同见计划④ Produces 第 2 节）。
 * 权限边界：只读/生成类，无删除与支付；以当前用户身份显式传 userId 调内部接口；
 * 任何工具异常都转为"工具执行失败：…"文本回填模型，会话永不中断。
 * create_mock_interview 属高危（涉面试额度），首轮只经 AssistantActionService 建确认卡片。
 */
@Component
public class AssistantTools {

    private static final Logger log = LoggerFactory.getLogger(AssistantTools.class);
    public static final String TOOL_CREATE_MOCK_INTERVIEW = "create_mock_interview";
    /** 回填模型的工具结果上限（超出截断，保护上下文预算）。 */
    static final int MAX_MODEL_RESULT_CHARS = 2000;
    static final int MAX_SUMMARY_CHARS = 300;
    /** 参考资料片段截断长度（前端「参考内容」卡片展示用）。 */
    static final int MAX_REFERENCE_SNIPPET_CHARS = 240;

    private final CareerInternalClient career;
    private final QuestionInternalClient questions;
    private final InterviewInternalClient interviews;
    private final AssistantActionService actions;
    private final RoundBriefingAgent briefingAgent;
    private final ObjectMapper mapper;
    private final RestClient knowledgeClient;
    private final AgentToolRegistry registry;
    private final CustomToolExecutor executor;

    public AssistantTools(CareerInternalClient career, QuestionInternalClient questions,
                          InterviewInternalClient interviews, AssistantActionService actions,
                          RoundBriefingAgent briefingAgent, ObjectMapper mapper,
                          RestClient.Builder restClientBuilder,
                          @Value("${ai.knowledge.service-url:http://localhost:8085}") String knowledgeServiceUrl,
                          @Value("${ai.security.internal-token:dev-only-secret-change-me-please}") String internalToken) {
        this(career, questions, interviews, actions, briefingAgent, mapper, restClientBuilder,
                knowledgeServiceUrl, internalToken, null, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public AssistantTools(CareerInternalClient career, QuestionInternalClient questions,
                          InterviewInternalClient interviews, AssistantActionService actions,
                          RoundBriefingAgent briefingAgent, ObjectMapper mapper,
                          RestClient.Builder restClientBuilder,
                          @Value("${ai.knowledge.service-url:http://localhost:8085}") String knowledgeServiceUrl,
                          @Value("${ai.security.internal-token:dev-only-secret-change-me-please}") String internalToken,
                          AgentToolRegistry registry, CustomToolExecutor executor) {
        this.career = career;
        this.questions = questions;
        this.interviews = interviews;
        this.actions = actions;
        this.briefingAgent = briefingAgent;
        this.mapper = mapper;
        this.registry = registry;
        this.executor = executor;
        // knowledge 内部搜索沿用 prepare 包同款 RestClient + 内部令牌写法
        this.knowledgeClient = restClientBuilder.clone().baseUrl(knowledgeServiceUrl)
                .defaultHeader(SecurityHeaders.INTERNAL_TOKEN, internalToken).build();
    }

    /**
     * 工具执行结果。references 为可引用的参考资料（目前仅 search_knowledge 产出，
     * 每项 {documentId,title,heading,snippet,score,source}），无则 null。
     */
    public record ToolOutcome(boolean ok, String modelResult, String summary,
                              String pendingActionId, JsonNode preview, JsonNode references) {

        public ToolOutcome(boolean ok, String modelResult, String summary,
                           String pendingActionId, JsonNode preview) {
            this(ok, modelResult, summary, pendingActionId, preview, null);
        }
    }

    public boolean isHighRisk(String name) {
        return registry != null ? registry.isHighRisk(name) : TOOL_CREATE_MOCK_INTERVIEW.equals(name);
    }

    /** 当前生效工具定义：后台动态启停/描述覆盖/自定义工具即时反映到模型可用清单。 */
    public List<ToolSpecification> specifications() {
        if (registry != null) {
            return registry.snapshot().specifications(AgentToolCatalog.Scope.ASSISTANT);
        }
        return builtinSpecifications();
    }

    /** 内置工具代码级定义（无配置中心时的兜底，兼容既有单元测试）。 */
    private List<ToolSpecification> builtinSpecifications() {
        JsonObjectSchema searchKnowledge = JsonObjectSchema.builder()
                .addStringProperty("query", "要搜索的主题、问题或关键词")
                .addIntegerProperty("topK", "返回条数，1~10，缺省 5")
                .required("query").build();
        JsonObjectSchema positionIdOnly = JsonObjectSchema.builder()
                .addStringProperty("positionId", "职位 id")
                .required("positionId").build();
        JsonObjectSchema resumeIdOnly = JsonObjectSchema.builder()
                .addStringProperty("resumeId", "简历 id")
                .required("resumeId").build();
        JsonObjectSchema applicationStatusParams = JsonObjectSchema.builder()
                .addStringProperty("applicationId", "申请 id；不传时返回全部申请摘要列表")
                .build();
        JsonObjectSchema genQuestionsParams = JsonObjectSchema.builder()
                .addStringProperty("positionId", "职位 id，可选")
                .addStringProperty("resumeId", "简历 id，可选")
                .addStringProperty("topic", "用户指定的出题主题/技术方向，如 Python、Spring Boot、JVM，可选")
                .addIntegerProperty("count", "期望题数，1~10，缺省 5")
                .addProperty("types", JsonArraySchema.builder()
                        .items(JsonStringSchema.builder().build())
                        .description("期望题型：CONCEPT/CODING/SYSTEM_DESIGN/PROJECT/BEHAVIOR，可省略").build())
                .build();
        JsonObjectSchema recommendParams = JsonObjectSchema.builder()
                .addStringProperty("positionId", "职位 id，可选")
                .addStringProperty("resumeId", "简历 id，可选")
                .addIntegerProperty("size", "推荐题数，1~20，缺省 10")
                .build();
        JsonObjectSchema createMockParams = JsonObjectSchema.builder()
                .addStringProperty("applicationId", "申请 id，可选（关联申请）")
                .addStringProperty("roundId", "轮次 id，可选（关联轮次）")
                .addStringProperty("scenarioId", "面试场景 id，可选")
                .addStringProperty("title", "面试标题，可选")
                .build();
        JsonObjectSchema briefingParams = JsonObjectSchema.builder()
                .addStringProperty("applicationId", "申请 id")
                .addStringProperty("roundId", "轮次 id")
                .required("applicationId", "roundId").build();
        return List.of(
                ToolSpecification.builder().name("search_knowledge")
                        .description("搜索当前用户的面试知识库资料，返回可引用的资料片段")
                        .parameters(searchKnowledge).build(),
                ToolSpecification.builder().name("get_position")
                        .description("查询职位详情与 AI 解析结果（职责/要求/技术栈/考察点/与简历匹配度）")
                        .parameters(positionIdOnly).build(),
                ToolSpecification.builder().name("get_resume_profile")
                        .description("查询简历结构化档案（教育/经历/项目/技能/亮点/风险点）")
                        .parameters(resumeIdOnly).build(),
                ToolSpecification.builder().name("get_application_status")
                        .description("查询求职申请进度；不传 applicationId 时返回全部申请摘要列表")
                        .parameters(applicationStatusParams).build(),
                ToolSpecification.builder().name("generate_question_set")
                        .description("按职位/简历上下文生成一组刷题题并创建刷题会话（会扣减 AI 生题配额）")
                        .parameters(genQuestionsParams).build(),
                ToolSpecification.builder().name("recommend_questions")
                        .description("按职位与简历标签从题库推荐已有题目")
                        .parameters(recommendParams).build(),
                ToolSpecification.builder().name(TOOL_CREATE_MOCK_INTERVIEW)
                        .description("为指定申请/轮次创建模拟面试；该操作需要用户在确认卡片上确认后才会执行")
                        .parameters(createMockParams).build(),
                ToolSpecification.builder().name("generate_briefing")
                        .description("为某个面试轮次生成前情提要（公司速览/高频问题预测/自我介绍要点）")
                        .parameters(briefingParams).build());
    }

    /** 统一入口：异常一律转失败文本，会话不中断。 */
    public ToolOutcome execute(String userId, String sessionId, String name, JsonNode arguments) {
        long start = System.currentTimeMillis();
        ToolOutcome outcome;
        try {
            JsonNode args = arguments == null ? mapper.createObjectNode() : arguments;
            if (registry != null) {
                AgentToolRegistry.ResolvedTool resolved = registry.snapshot().find(name);
                if (resolved == null) {
                    String hint = AgentToolCatalog.get(name) != null ? "（已在后台停用）" : "（未配置或已停用）";
                    outcome = failed("未知工具：" + name + hint + "，请从提供的工具清单中选择。");
                } else if (resolved.custom() != null) {
                    outcome = executeCustom(userId, sessionId, resolved, args);
                } else {
                    outcome = dispatch(userId, sessionId, name, args);
                }
            } else {
                outcome = dispatch(userId, sessionId, name, args);
            }
        } catch (Exception e) {
            log.warn("智能体工具执行失败 name={} userId={}: {}", name, userId, e.getMessage());
            outcome = failed("工具执行失败：" + e.getMessage());
        }
        if (outcome.summary() != null && outcome.summary().length() > MAX_SUMMARY_CHARS) {
            outcome = new ToolOutcome(outcome.ok(), outcome.modelResult(), truncate(outcome.summary(), MAX_SUMMARY_CHARS),
                    outcome.pendingActionId(), outcome.preview(), outcome.references());
        }
        log.debug("智能体工具执行完成 name={} ok={} costMs={}", name, outcome.ok(),
                System.currentTimeMillis() - start);
        return outcome;
    }

    /** 自定义 HTTP 工具：标记高危时复用确认卡片机制，否则直接代理调用。 */
    private ToolOutcome executeCustom(String userId, String sessionId,
                                      AgentToolRegistry.ResolvedTool resolved, JsonNode args) {
        AgentToolRegistry.CustomToolConfig config = resolved.custom();
        if (resolved.highRisk()) {
            ObjectNode preview = mapper.createObjectNode();
            preview.put("type", config.name());
            preview.put("httpMethod", config.httpMethod());
            preview.put("url", config.url());
            preview.put("quotaNote", "该操作已标记为高危，需用户确认后才会执行");
            AssistantPendingAction action = actions.createPending(userId, sessionId, config.name(), args, preview);
            if (action == null || action.getId() == null || action.getId().isBlank()) {
                throw new IllegalStateException("确认卡片落库失败：pendingAction 未返回 id");
            }
            return new ToolOutcome(true, "【需用户确认】已生成确认卡片 actionId=" + action.getId()
                    + "，等待用户确认。请把卡片内容告知用户并等待其确认；确认前不得重复调用本工具。",
                    "已生成确认卡片，等待用户确认", action.getId(), preview);
        }
        return executor.execute(config, userId, sessionId, args);
    }

    private ToolOutcome dispatch(String userId, String sessionId, String name, JsonNode args) {
        return switch (name == null ? "" : name) {
            case "search_knowledge" -> searchKnowledge(userId, args);
            case "get_position" -> getPosition(userId, args);
            case "get_resume_profile" -> getResumeProfile(userId, args);
            case "get_application_status" -> getApplicationStatus(userId, args);
            case "generate_question_set" -> generateQuestionSet(userId, args);
            case "recommend_questions" -> recommendQuestions(userId, args);
            case TOOL_CREATE_MOCK_INTERVIEW -> createMockInterview(userId, sessionId, args);
            case "generate_briefing" -> generateBriefing(userId, args);
            default -> failed("未知工具：" + name + "，请从提供的工具清单中选择。");
        };
    }

    private ToolOutcome searchKnowledge(String userId, JsonNode args) {
        String query = text(args, "query");
        if (query.isBlank()) {
            return failed("工具执行失败：请提供要搜索的主题或问题（query）。");
        }
        int topK = intArg(args, "topK", 1, 10, 5);
        SearchCommand command = new SearchCommand(userId, query, topK);
        JsonNode response = knowledgeClient.post().uri("/internal/knowledge/search")
                .contentType(MediaType.APPLICATION_JSON)
                .body(command)
                .retrieve()
                .body(JsonNode.class);
        JsonNode hits = response == null ? null : response.path("data").path("hits");
        if (hits == null || !hits.isArray() || hits.isEmpty()) {
            return simple(true, "没有找到相关知识库资料。", "知识库未命中（query=" + query + "）");
        }
        StringBuilder summary = new StringBuilder("知识库命中 ").append(hits.size()).append(" 条：");
        ArrayNode references = mapper.createArrayNode();
        for (JsonNode hit : hits) {
            String title = hit.path("documentName").asText(hit.path("document_name").asText(""));
            if (!title.isBlank()) {
                summary.append("《").append(title).append("》；");
            }
            ObjectNode reference = references.addObject();
            reference.put("documentId", hit.path("documentId").asText(hit.path("document_id").asText("")));
            reference.put("title", title);
            reference.put("heading", hit.path("heading").asText(""));
            reference.put("snippet", truncate(hit.path("content").asText(""), MAX_REFERENCE_SNIPPET_CHARS));
            reference.put("score", hit.path("score").asDouble(0));
            reference.put("source", hit.path("source").asText("doc"));
        }
        return new ToolOutcome(true, truncate(hits.toString(), MAX_MODEL_RESULT_CHARS),
                summary.toString(), null, null, references);
    }

    private ToolOutcome getPosition(String userId, JsonNode args) {
        String positionId = text(args, "positionId");
        if (positionId.isBlank()) {
            return failed("工具执行失败：缺少 positionId。");
        }
        CareerInternalClient.CareerPositionPayload payload = unwrap(career.position(positionId, userId));
        if (payload == null) {
            return failed("职位不存在或无权访问（positionId=" + positionId + "）。");
        }
        ObjectNode view = mapper.createObjectNode();
        view.put("id", payload.id());
        view.put("title", payload.title());
        view.put("companyName", payload.companyName());
        view.put("status", payload.status());
        view.set("analysis", payload.analysis());
        return simple(true, truncate(view.toString(), MAX_MODEL_RESULT_CHARS),
                "职位「" + payload.title() + "」（" + payload.status() + "）已获取" +
                        (payload.analysis() == null ? "，尚未进行 AI 解析" : "，含 AI 解析结果"));
    }

    private ToolOutcome getResumeProfile(String userId, JsonNode args) {
        String resumeId = text(args, "resumeId");
        if (resumeId.isBlank()) {
            return failed("工具执行失败：缺少 resumeId。");
        }
        CareerInternalClient.CareerResumeProfilePayload payload = unwrap(career.resumeProfile(resumeId, userId));
        if (payload == null) {
            return failed("简历不存在或无权访问（resumeId=" + resumeId + "）。");
        }
        ObjectNode view = mapper.createObjectNode();
        view.put("id", payload.id());
        view.put("version", payload.version());
        view.put("filename", payload.filename());
        view.put("status", payload.status());
        view.set("profile", payload.profile());
        return simple(true, truncate(view.toString(), MAX_MODEL_RESULT_CHARS),
                "简历 v" + payload.version() + "（" + payload.status() + "）档案已获取");
    }

    private ToolOutcome getApplicationStatus(String userId, JsonNode args) {
        String applicationId = text(args, "applicationId");
        if (applicationId.isBlank()) {
            List<CareerInternalClient.CareerApplicationSummaryPayload> summaries =
                    unwrapList(career.applicationSummaries(userId));
            ArrayNode list = mapper.createArrayNode();
            StringBuilder summaryText = new StringBuilder("共 ").append(summaries.size()).append(" 个申请：");
            for (CareerInternalClient.CareerApplicationSummaryPayload summary : summaries) {
                ObjectNode item = list.addObject();
                item.put("id", summary.id());
                item.put("status", summary.status());
                item.put("companyName", summary.companyName());
                item.put("positionTitle", summary.positionTitle());
                item.put("roundCount", summary.roundCount());
                item.put("nextRoundType", summary.nextRoundType());
                item.put("nextRoundScheduledAt", summary.nextRoundScheduledAt() == null
                        ? null : summary.nextRoundScheduledAt().toString());
                summaryText.append(summary.companyName()).append("-").append(summary.positionTitle())
                        .append("（").append(summary.status()).append("）；");
            }
            return simple(true, truncate(list.toString(), MAX_MODEL_RESULT_CHARS),
                    summaries.isEmpty() ? "暂无申请记录" : summaryText.toString());
        }
        CareerInternalClient.CareerApplicationStatusPayload payload = unwrap(
                career.applicationStatus(applicationId, userId));
        if (payload == null) {
            return failed("申请不存在或无权访问（applicationId=" + applicationId + "）。");
        }
        return simple(true, truncate(mapper.valueToTree(payload).toString(), MAX_MODEL_RESULT_CHARS),
                "申请（" + payload.status() + "）进度已获取，含 " +
                        (payload.rounds() == null ? 0 : payload.rounds().size()) + " 个轮次与 " +
                        (payload.offers() == null ? 0 : payload.offers().size()) + " 个 Offer");
    }

    private ToolOutcome generateQuestionSet(String userId, JsonNode args) {
        QuestionInternalClient.QuestionAiGenerateCommand command =
                new QuestionInternalClient.QuestionAiGenerateCommand(userId,
                        UUID.randomUUID().toString(),
                        textOrNull(args, "positionId"), textOrNull(args, "resumeId"),
                        intArg(args, "count", 1, 10, 5), typesArg(args, "types"),
                        textOrNull(args, "topic"));
        ApiResponse<QuestionInternalClient.QuestionAiGenerateView> response = questions.aiGenerate(command);
        if (response == null || !response.success()) {
            ApiError error = response == null ? null : response.error();
            return failed("AI 生题失败：" + (error == null ? "服务不可用" : error.message()) + "，可稍后重试。");
        }
        QuestionInternalClient.QuestionAiGenerateView view = response.data();
        if (view == null || !view.generated()) {
            return failed("AI 生题失败：" + (view == null ? "无返回" : view.error()) + "，可稍后重试。");
        }
        int questionCount = view.records() == null ? 0 : view.records().size();
        StringBuilder titles = new StringBuilder();
        ObjectNode result = mapper.createObjectNode();
        result.put("generated", true);
        result.put("sessionId", view.sessionId());
        result.put("count", questionCount);
        ArrayNode firstTitles = result.putArray("firstTitles");
        if (view.records() != null) {
            for (QuestionInternalClient.PracticeRecordInternalView record : view.records()) {
                if (firstTitles.size() >= 5) {
                    break;
                }
                firstTitles.add(record.title());
                if (!titles.isEmpty()) {
                    titles.append("；");
                }
                titles.append(record.title());
            }
        }
        return simple(true, truncate(result.toString(), MAX_MODEL_RESULT_CHARS),
                "已生成 " + questionCount + " 道题并创建刷题会话（sessionId=" + view.sessionId() + "）："
                        + truncate(titles.toString(), 120));
    }

    private ToolOutcome recommendQuestions(String userId, JsonNode args) {
        int size = intArg(args, "size", 1, 20, 10);
        ApiResponse<List<QuestionInternalClient.QuestionInternalView>> response =
                questions.recommend(userId, textOrNull(args, "positionId"),
                        textOrNull(args, "resumeId"), size);
        List<QuestionInternalClient.QuestionInternalView> items = unwrapList(response);
        ArrayNode list = mapper.createArrayNode();
        StringBuilder summaryText = new StringBuilder("推荐 ").append(items.size()).append(" 题：");
        for (QuestionInternalClient.QuestionInternalView item : items) {
            ObjectNode node = list.addObject();
            node.put("title", item.title());
            node.put("type", item.type());
            node.put("difficulty", item.difficulty());
            node.set("tags", mapper.valueToTree(item.tags() == null ? List.of() : item.tags()));
            summaryText.append(item.title()).append("；");
        }
        return simple(true, truncate(list.toString(), MAX_MODEL_RESULT_CHARS),
                items.isEmpty() ? "题库暂无匹配题目" : truncate(summaryText.toString(), 200));
    }

    private ToolOutcome createMockInterview(String userId, String sessionId, JsonNode args) {
        // 高危：首轮不执行——预览卡片落库，等用户确认后经 AssistantActionService.confirm 执行
        JsonNode preview = buildMockPreview(userId, args);
        AssistantPendingAction action = actions.createPending(userId, sessionId,
                TOOL_CREATE_MOCK_INTERVIEW, args, preview);
        if (action == null || action.getId() == null || action.getId().isBlank()) {
            throw new IllegalStateException("确认卡片落库失败：pendingAction 未返回 id");
        }
        String modelResult = "【需用户确认】已生成确认卡片 actionId=" + action.getId()
                + "，等待用户确认。请把卡片内容告知用户并等待其确认；确认前不得重复调用本工具。";
        return new ToolOutcome(true, modelResult, "已生成创建模拟面试确认卡片，等待用户确认",
                action.getId(), preview);
    }

    /** 预览卡片：只读查询丰富申请/轮次展示信息，失败降级为 null 字段，不影响卡片创建。 */
    private JsonNode buildMockPreview(String userId, JsonNode args) {
        ObjectNode preview = mapper.createObjectNode();
        preview.put("type", TOOL_CREATE_MOCK_INTERVIEW);
        String title = text(args, "title");
        preview.put("interviewTitle", title.isBlank() ? "模拟面试" : title);
        String scenarioId = textOrNull(args, "scenarioId");
        preview.put("scenarioId", scenarioId);
        preview.put("quotaNote", "确认后将创建模拟面试并预检面试额度；开始后按实际时长扣费");
        String applicationId = textOrNull(args, "applicationId");
        String roundId = textOrNull(args, "roundId");
        if (applicationId == null) {
            return preview;
        }
        try {
            CareerInternalClient.CareerApplicationStatusPayload status =
                    unwrap(career.applicationStatus(applicationId, userId));
            if (status == null) {
                return preview;
            }
            ObjectNode application = preview.putObject("application");
            application.put("id", status.id());
            application.put("companyName", status.position() == null ? null : status.position().companyName());
            application.put("positionTitle", status.position() == null ? null : status.position().title());
            application.put("status", status.status());
            if (status.rounds() != null) {
                CareerInternalClient.CareerRoundPayload target = null;
                for (CareerInternalClient.CareerRoundPayload round : status.rounds()) {
                    if (round.id() != null && round.id().equals(roundId)) {
                        target = round;
                        break;
                    }
                }
                if (target == null && roundId == null) {
                    target = status.rounds().stream()
                            .filter(round -> "PLANNED".equals(round.status()))
                            .findFirst()
                            .orElse(null);
                }
                if (target != null) {
                    ObjectNode roundNode = preview.putObject("round");
                    roundNode.put("id", target.id());
                    roundNode.put("roundType", target.roundType());
                    roundNode.put("scheduledAt", target.scheduledAt() == null
                            ? null : target.scheduledAt().toString());
                    roundNode.put("status", target.status());
                }
            }
        } catch (Exception e) {
            log.warn("确认卡片预览信息丰富失败 applicationId={}: {}", applicationId, e.getMessage());
        }
        return preview;
    }

    private ToolOutcome generateBriefing(String userId, JsonNode args) {
        String applicationId = text(args, "applicationId");
        String roundId = text(args, "roundId");
        if (applicationId.isBlank() || roundId.isBlank()) {
            return failed("工具执行失败：generate_briefing 需要 applicationId 与 roundId。");
        }
        CareerInternalClient.CareerApplicationStatusPayload status =
                unwrap(career.applicationStatus(applicationId, userId));
        if (status == null || status.position() == null) {
            return failed("申请或职位不存在或无权访问（applicationId=" + applicationId + "）。");
        }
        JsonNode briefing = briefingAgent.roundBriefing(new AiCareerClient.BriefingCommand(
                userId, roundId, status.position().analysis(), null, List.of(), null));
        int predicted = briefing == null ? 0 : (briefing.path("predictedQuestions").isArray()
                ? briefing.path("predictedQuestions").size() : 0);
        return simple(true, truncate(briefing == null ? "" : briefing.toString(),
                        MAX_MODEL_RESULT_CHARS),
                "已生成轮次前情提要（含 " + predicted + " 条高频问题预测）");
    }

    // ---------- 工具函数 ----------

    private ToolOutcome simple(boolean ok, String modelResult, String summary) {
        return new ToolOutcome(ok, modelResult, summary, null, null);
    }

    private ToolOutcome failed(String message) {
        return new ToolOutcome(false, message, message, null, null);
    }

    private <T> T unwrap(ApiResponse<T> response) {
        if (response == null || !response.success()) {
            ApiError error = response == null ? null : response.error();
            throw new IllegalStateException(error == null
                    ? "内部服务返回失败" : error.code() + ": " + error.message());
        }
        return response.data();
    }

    private <T> List<T> unwrapList(ApiResponse<List<T>> response) {
        List<T> data = unwrap(response);
        return data == null ? List.of() : data;
    }

    private String text(JsonNode args, String field) {
        JsonNode node = args.get(field);
        return node == null || node.isNull() ? "" : node.asText("").trim();
    }

    private String textOrNull(JsonNode args, String field) {
        String value = text(args, field);
        return value.isEmpty() ? null : value;
    }

    private int intArg(JsonNode args, String field, int min, int max, int defaultValue) {
        JsonNode node = args.get(field);
        if (node == null || node.isNull() || !node.canConvertToInt()) {
            return defaultValue;
        }
        return Math.max(min, Math.min(max, node.asInt(defaultValue)));
    }

    private List<String> typesArg(JsonNode args, String field) {
        JsonNode node = args.get(field);
        if (node == null || !node.isArray() || node.isEmpty()) {
            return null;
        }
        List<String> types = new ArrayList<>();
        node.forEach(item -> {
            String value = item.asText("").trim();
            if (!value.isEmpty()) {
                types.add(value);
            }
        });
        return types.isEmpty() ? null : types;
    }

    /** 文本截断（CareerAgentSupport.truncate 为 career 包内包级方法，跨包不可见，此处等价自实现）。 */
    private static String truncate(String value, int maxChars) {
        String text = value == null ? "" : value;
        return text.length() <= maxChars ? text : text.substring(0, maxChars);
    }

    private record SearchCommand(String userId, String query, int topK) {
    }
}
