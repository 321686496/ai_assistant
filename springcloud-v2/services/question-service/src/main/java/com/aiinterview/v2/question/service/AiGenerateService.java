package com.aiinterview.v2.question.service;

import com.aiinterview.v2.common.api.ApiError;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.common.feign.client.AiQuestionsClient;
import com.aiinterview.v2.common.feign.client.AiQuestionsClient.QuestionGenCommand;
import com.aiinterview.v2.common.feign.client.CareerInternalClient;
import com.aiinterview.v2.common.feign.client.CareerInternalClient.CareerPositionPayload;
import com.aiinterview.v2.common.feign.client.CareerInternalClient.CareerResumeProfilePayload;
import com.aiinterview.v2.common.quota.QuotaKeys;
import com.aiinterview.v2.question.dto.AiGenerateCommand;
import com.aiinterview.v2.question.dto.AiGenerateView;
import com.aiinterview.v2.question.dto.PracticeRecordView;
import com.aiinterview.v2.question.entity.PracticeRecord;
import com.aiinterview.v2.question.entity.PracticeSession;
import com.aiinterview.v2.question.entity.PracticeSource;
import com.aiinterview.v2.question.entity.Question;
import com.aiinterview.v2.question.entity.QuestionType;
import com.aiinterview.v2.question.repository.PracticeRecordRepository;
import com.aiinterview.v2.question.repository.PracticeSessionRepository;
import com.aiinterview.v2.question.repository.QuestionRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * AI 生题与采纳入库。溯源硬约束：AI 题组永不写 Question 表，只随会话预创建进
 * PracticeRecord.generatedQuestionJson；用户采纳（adopt）才以 AI_ADOPTED/PUBLISHED 入库并回写
 * record.questionId（重复采纳幂等返回已有题目）。
 * 生题配额 key=aiQuestionGen，operationId=question:ai-generate:{requestId}，AI 失败由网关退款并返回 generated=false。
 */
@Service
public class AiGenerateService {

    private static final Logger log = LoggerFactory.getLogger(AiGenerateService.class);
    static final int DEFAULT_COUNT = 5;
    static final int MAX_COUNT = 10;
    private static final int TITLE_FALLBACK_LENGTH = 60;

    private final PracticeSessionRepository sessionRepository;
    private final PracticeRecordRepository recordRepository;
    private final QuestionRepository questionRepository;
    private final CareerInternalClient careerInternalClient;
    private final QuestionAiGateway aiGateway;
    private final AiQuestionsClient aiQuestionsClient;
    private final ObjectMapper mapper;

    public AiGenerateService(PracticeSessionRepository sessionRepository,
                             PracticeRecordRepository recordRepository,
                             QuestionRepository questionRepository,
                             CareerInternalClient careerInternalClient,
                             QuestionAiGateway aiGateway,
                             AiQuestionsClient aiQuestionsClient,
                             ObjectMapper mapper) {
        this.sessionRepository = sessionRepository;
        this.recordRepository = recordRepository;
        this.questionRepository = questionRepository;
        this.careerInternalClient = careerInternalClient;
        this.aiGateway = aiGateway;
        this.aiQuestionsClient = aiQuestionsClient;
        this.mapper = mapper;
    }

    public AiGenerateView generate(String userId, AiGenerateCommand command) {
        int count = command.count() == null || command.count() <= 0
                ? DEFAULT_COUNT : Math.min(command.count(), MAX_COUNT);
        List<String> types = command.types() == null ? List.of()
                : command.types().stream()
                        .map(type -> QuestionType.parseOrDefault(type, null))
                        .filter(type -> type != null)
                        .map(type -> type.name())
                        .distinct()
                        .toList();
        String rid = QuestionAiGateway.normalizeRequestId(command.requestId());
        JsonNode positionAnalysis = fetchPositionAnalysis(userId, command.positionId());
        JsonNode resumeProfile = fetchResumeProfile(userId, command.resumeId());

        // 解析与校验放进 Supplier：空题组/解析失败抛 BusinessException → 网关视为 AI 失败统一退款
        QuestionAiGateway.AiCallResult result = aiGateway.call(userId, QuotaKeys.AI_QUESTION_GEN,
                "ai-generate", rid, "AI 生题",
                () -> parseQuestionSet(aiQuestionsClient.generateQuestionSet(new QuestionGenCommand(
                        userId, rid, positionAnalysis, resumeProfile, count,
                        types.isEmpty() ? null : types, command.topic()))));
        if (!result.generated()) {
            return new AiGenerateView(false, null, List.of(), result.error());
        }
        List<String> questionJsons = new ArrayList<>();
        for (JsonNode question : result.payload().path("questions")) {
            if (question.isObject() && !question.path("content").asText("").isBlank()) {
                questionJsons.add(question.toString());
            }
        }
        if (questionJsons.isEmpty()) {
            return new AiGenerateView(false, null, List.of(), "AI 未产出有效题目，可稍后重试");
        }
        ObjectNode context = mapper.createObjectNode();
        if (command.positionId() != null && !command.positionId().isBlank()) {
            context.put("positionId", command.positionId());
        }
        if (command.resumeId() != null && !command.resumeId().isBlank()) {
            context.put("resumeId", command.resumeId());
        }
        if (command.topic() != null && !command.topic().isBlank()) {
            context.put("topic", command.topic());
        }
        context.put("requestId", rid);
        context.put("count", count);
        if (!types.isEmpty()) {
            context.set("types", mapper.valueToTree(types));
        }
        PracticeSession session = PracticeSession.create(UUID.randomUUID().toString(), userId,
                PracticeSource.AI_GENERATED, context.toString(), List.of(), command.gradingMode());
        sessionRepository.save(session);
        List<PracticeRecord> records = new ArrayList<>();
        List<PracticeRecordView> views = new ArrayList<>();
        for (String questionJson : questionJsons) {
            PracticeRecord record = PracticeRecord.forGeneratedQuestion(UUID.randomUUID().toString(),
                    session.getId(), questionJson);
            record.setQuestionOrder(records.size());
            records.add(record);
            views.add(PracticeRecordView.of(record, null, mapper));
        }
        recordRepository.saveAll(records);
        return new AiGenerateView(true, session.getId(), views, null);
    }

    /**
     * 采纳入库：只有 AI 生成的题（generatedQuestionJson 非空）可采纳，入库即 AI_ADOPTED/PUBLISHED。
     * 返回实体，由端点决定视图形状（管理端字段全开，含 referenceAnswer）。
     */
    @Transactional
    public Question adopt(String userId, String recordId) {
        PracticeRecord record = recordRepository.findById(recordId)
                .orElseThrow(() -> BusinessException.notFound("RECORD_NOT_FOUND", "作答记录不存在"));
        PracticeSession session = sessionRepository.findById(record.getSessionId())
                .orElseThrow(() -> BusinessException.notFound("SESSION_NOT_FOUND", "刷题会话不存在"));
        if (!session.getUserId().equals(userId)) {
            throw BusinessException.notFound("RECORD_NOT_FOUND", "作答记录不存在");
        }
        if (record.getGeneratedQuestionJson() == null) {
            throw BusinessException.badRequest("NOT_AI_QUESTION", "仅 AI 生成的题目可采纳入库");
        }
        // 幂等：已采纳（含题库题仍存在）直接返回，不重复建题；题目被后台删除时重建并重新回写
        if (record.isAdopted()) {
            Question existing = questionRepository.findById(record.getQuestionId()).orElse(null);
            if (existing != null) {
                return existing;
            }
        }
        JsonNode generated = parseGeneratedQuestion(record.getGeneratedQuestionJson());
        Question question = Question.adopt(UUID.randomUUID().toString(), userId,
                titleOf(generated), generated.path("content").asText(""),
                QuestionType.parseOrDefault(generated.path("type").asText(null), QuestionType.CONCEPT),
                PracticeRecordView.stringList(generated.path("tags")),
                generated.path("referenceAnswer").asText(""));
        questionRepository.save(question);
        record.markAdopted(question.getId());
        recordRepository.save(record);
        return question;
    }

    /** 职位分析预取：career-service 不可用宽容降级为 null（生题不因上下文缺失阻塞）。 */
    private JsonNode fetchPositionAnalysis(String userId, String positionId) {
        if (positionId == null || positionId.isBlank()) {
            return null;
        }
        try {
            CareerPositionPayload position = careerInternalClient.position(positionId, userId).data();
            return position == null ? null : position.analysis();
        } catch (Exception e) {
            log.warn("生题预取职位分析失败 positionId={}: {}", positionId, e.getMessage());
            return null;
        }
    }

    private JsonNode fetchResumeProfile(String userId, String resumeId) {
        if (resumeId == null || resumeId.isBlank()) {
            return null;
        }
        try {
            CareerResumeProfilePayload resume = careerInternalClient.resumeProfile(resumeId, userId).data();
            return resume == null ? null : resume.profile();
        } catch (Exception e) {
            log.warn("生题预取简历档案失败 resumeId={}: {}", resumeId, e.getMessage());
            return null;
        }
    }

    private JsonNode parseQuestionSet(ApiResponse<JsonNode> response) {
        if (response == null || !response.success()) {
            ApiError error = response == null ? null : response.error();
            throw BusinessException.badRequest(error == null ? "AI_UNAVAILABLE" : error.code(),
                    error == null ? "AI 服务返回失败" : error.message());
        }
        JsonNode data = response.data();
        if (data == null || !data.path("generated").asBoolean(false)
                || !data.path("questions").isArray() || data.path("questions").isEmpty()) {
            throw BusinessException.badRequest("AI_EMPTY_RESULT", "AI 未产出有效题目");
        }
        return data;
    }

    private JsonNode parseGeneratedQuestion(String json) {
        try {
            JsonNode node = mapper.readTree(json);
            if (node.isObject()) {
                return node;
            }
        } catch (Exception e) {
            log.warn("AI 题原始 JSON 解析失败: {}", e.getMessage());
        }
        throw BusinessException.badRequest("INVALID_AI_QUESTION", "AI 题数据已损坏，无法采纳");
    }

    private String titleOf(JsonNode generated) {
        String title = generated.path("title").asText("");
        if (!title.isBlank()) {
            return title.trim();
        }
        String content = generated.path("content").asText("");
        return content.length() > TITLE_FALLBACK_LENGTH ? content.substring(0, TITLE_FALLBACK_LENGTH) : content;
    }
}
