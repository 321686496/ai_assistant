package com.aiinterview.v2.question.service;

import com.aiinterview.v2.common.api.ApiError;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.common.feign.client.AiQuestionsClient;
import com.aiinterview.v2.common.feign.client.AiQuestionsClient.FeedbackCommand;
import com.aiinterview.v2.question.dto.AnswerResultView;
import com.aiinterview.v2.question.dto.AnswerSubmitCommand;
import com.aiinterview.v2.question.dto.PracticeRecordView;
import com.aiinterview.v2.question.dto.PracticeSessionCreateCommand;
import com.aiinterview.v2.question.dto.PracticeSessionView;
import com.aiinterview.v2.question.dto.SelfRatingCommand;
import com.aiinterview.v2.question.entity.PracticeRecord;
import com.aiinterview.v2.question.entity.PracticeSession;
import com.aiinterview.v2.question.entity.PracticeSessionStatus;
import com.aiinterview.v2.question.entity.PracticeSource;
import com.aiinterview.v2.question.entity.Question;
import com.aiinterview.v2.question.entity.QuestionStatus;
import com.aiinterview.v2.question.entity.SelfRating;
import com.aiinterview.v2.question.repository.PracticeRecordRepository;
import com.aiinterview.v2.question.repository.PracticeSessionRepository;
import com.aiinterview.v2.question.repository.QuestionRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 刷题会话闭环：创建（预创建全部 record）→ 列表/详情 → 逐题作答（AI 批改）→ 自评 → 结束。
 * 约束：AI 批改失败不阻塞作答落库（feedbackGenerated=false，永不抛 5xx）；
 * 作答按 recordId 提交且只允许一次；会话/记录归属校验失败一律 404。
 */
@Service
public class PracticeSessionService {

    private static final int DEFAULT_PAGE_SIZE = 10;
    private static final int MAX_PAGE_SIZE = 50;

    private final PracticeSessionRepository sessionRepository;
    private final PracticeRecordRepository recordRepository;
    private final QuestionRepository questionRepository;
    private final RecommendService recommendService;
    private final QuestionAiGateway aiGateway;
    private final AiQuestionsClient aiQuestionsClient;
    private final ObjectMapper mapper;

    public PracticeSessionService(PracticeSessionRepository sessionRepository,
                                  PracticeRecordRepository recordRepository,
                                  QuestionRepository questionRepository,
                                  RecommendService recommendService,
                                  QuestionAiGateway aiGateway,
                                  AiQuestionsClient aiQuestionsClient,
                                  ObjectMapper mapper) {
        this.sessionRepository = sessionRepository;
        this.recordRepository = recordRepository;
        this.questionRepository = questionRepository;
        this.recommendService = recommendService;
        this.aiGateway = aiGateway;
        this.aiQuestionsClient = aiQuestionsClient;
        this.mapper = mapper;
    }

    @Transactional
    public PracticeSessionView create(String userId, PracticeSessionCreateCommand command) {
        PracticeSource source = PracticeSource.parseOrDefault(command.source(), PracticeSource.BANK_RECOMMEND);
        if (source == PracticeSource.AI_GENERATED) {
            throw BusinessException.badRequest("INVALID_SOURCE", "AI 生题会话请使用 POST /questions/ai-generate 创建");
        }
        List<Question> questions;
        if (source == PracticeSource.MANUAL) {
            if (command.questionIds() == null || command.questionIds().isEmpty()) {
                throw BusinessException.badRequest("EMPTY_QUESTION_IDS", "自选刷题必须携带 questionIds");
            }
            List<Question> selected = questionRepository.findByIdIn(command.questionIds());
            questions = selected.stream().filter(q -> q.getStatus() == QuestionStatus.PUBLISHED).toList();
            if (questions.isEmpty()) {
                throw BusinessException.badRequest("QUESTION_NOT_PRACTICABLE", "所选题目均不可练习（需 PUBLISHED 状态）");
            }
        } else {
            questions = recommendService.recommend(userId, command.positionId(), command.resumeId(), command.size());
            if (questions.isEmpty()) {
                throw BusinessException.badRequest("EMPTY_BANK", "题库暂无可推荐题目，请先发布题目或使用 AI 生题");
            }
        }
        ObjectNode context = mapper.createObjectNode();
        if (command.positionId() != null && !command.positionId().isBlank()) {
            context.put("positionId", command.positionId());
        }
        if (command.resumeId() != null && !command.resumeId().isBlank()) {
            context.put("resumeId", command.resumeId());
        }
        PracticeSession session = PracticeSession.create(UUID.randomUUID().toString(), userId, source,
                context.size() == 0 ? null : context.toString(),
                questions.stream().map(Question::getId).toList());
        sessionRepository.save(session);

        // 会话创建即预创建全部作答记录：作答按 recordId 提交，天然防重复且会话可恢复
        List<PracticeRecord> records = new ArrayList<>();
        List<PracticeRecordView> views = new ArrayList<>();
        for (Question question : questions) {
            PracticeRecord record = PracticeRecord.forBankQuestion(UUID.randomUUID().toString(),
                    session.getId(), question.getId());
            records.add(record);
            views.add(PracticeRecordView.of(record, question, mapper));
        }
        recordRepository.saveAll(records);
        return PracticeSessionView.of(session, views, mapper);
    }

    @Transactional(readOnly = true)
    public List<PracticeSessionView> list(String userId, String status, int page, int size) {
        int safeSize = Math.min(Math.max(size <= 0 ? DEFAULT_PAGE_SIZE : size, 1), MAX_PAGE_SIZE);
        PageRequest pageRequest = PageRequest.of(Math.max(page, 0), safeSize,
                Sort.by(Sort.Direction.DESC, "createdAt"));
        PracticeSessionStatus filter = parseStatus(status);
        Page<PracticeSession> result = filter == null
                ? sessionRepository.findByUserId(userId, pageRequest)
                : sessionRepository.findByUserIdAndStatus(userId, filter, pageRequest);
        return result.getContent().stream()
                .map(session -> PracticeSessionView.of(session, mapper))
                .toList();
    }

    @Transactional(readOnly = true)
    public PracticeSessionView detail(String userId, String sessionId) {
        PracticeSession session = requireSession(userId, sessionId);
        List<PracticeRecordView> records = recordRepository.findBySessionIdOrderByAnsweredAtAsc(sessionId).stream()
                .map(record -> PracticeRecordView.of(record,
                        record.getQuestionId() == null ? null
                                : questionRepository.findById(record.getQuestionId()).orElse(null),
                        mapper))
                .toList();
        return PracticeSessionView.of(session, records, mapper);
    }

    @Transactional
    public AnswerResultView answer(String userId, String sessionId, AnswerSubmitCommand command) {
        PracticeSession session = requireSession(userId, sessionId);
        if (!session.isOngoing()) {
            throw BusinessException.conflict("SESSION_FINISHED", "刷题会话已结束，不能再作答");
        }
        PracticeRecord record = recordRepository.findByIdAndSessionId(command.recordId(), sessionId)
                .orElseThrow(() -> BusinessException.notFound("RECORD_NOT_FOUND", "作答记录不存在"));
        if (record.isAnswered()) {
            throw BusinessException.conflict("RECORD_ANSWERED", "该题已作答，可在原记录上进行自评");
        }
        String questionType = null;
        String referenceAnswer = null;
        JsonNode questionJson = null;
        Question bankQuestion = null;
        if (record.getQuestionId() != null) {
            bankQuestion = questionRepository.findById(record.getQuestionId())
                    .orElseThrow(() -> BusinessException.notFound("QUESTION_NOT_FOUND", "题目不存在或已删除"));
            questionType = bankQuestion.getType().name();
            referenceAnswer = bankQuestion.getReferenceAnswer();
            questionJson = questionToJson(bankQuestion);
        } else if (record.getGeneratedQuestionJson() != null) {
            questionJson = readTree(record.getGeneratedQuestionJson());
            if (questionJson != null) {
                questionType = textOrNull(questionJson, "type");
                referenceAnswer = textOrNull(questionJson, "referenceAnswer");
            }
        } else {
            throw BusinessException.badRequest("RECORD_NO_QUESTION", "该记录未关联任何题目");
        }
        // AI 批改：不扣配额（quotaKey=null），requestId 幂等；失败不阻塞作答落库
        final JsonNode feedbackQuestionJson = questionJson;
        final String feedbackQuestionType = questionType;
        final String feedbackReferenceAnswer = referenceAnswer;
        String rid = QuestionAiGateway.normalizeRequestId(command.requestId());
        QuestionAiGateway.AiCallResult result = aiGateway.call(userId, null, "feedback", rid, "作答批改",
                () -> unwrapAi(aiQuestionsClient.feedback(new FeedbackCommand(userId, record.getId(),
                        feedbackQuestionJson, feedbackQuestionType, command.userAnswer(), feedbackReferenceAnswer))));
        record.answer(command.userAnswer());
        if (result.generated() && result.payload() != null) {
            record.attachFeedback(result.payload().path("feedback").toString());
        }
        recordRepository.save(record);
        PracticeRecordView view = PracticeRecordView.of(record, bankQuestion, mapper);
        return new AnswerResultView(view, result.generated(), result.error());
    }

    @Transactional
    public PracticeRecordView applySelfRating(String userId, String sessionId, String recordId,
                                              SelfRatingCommand command) {
        requireSession(userId, sessionId);
        // 自评值合法性先于记录归属校验：非法值属请求参数错误（400），与计划测试用例一致
        SelfRating rating = SelfRating.parse(command.selfRating());
        if (rating == null) {
            throw BusinessException.badRequest("INVALID_SELF_RATING", "自评必须为 MASTERED / FUZZY / FAILED 之一");
        }
        PracticeRecord record = recordRepository.findByIdAndSessionId(recordId, sessionId)
                .orElseThrow(() -> BusinessException.notFound("RECORD_NOT_FOUND", "作答记录不存在"));
        record.applySelfRating(rating);
        recordRepository.save(record);
        return PracticeRecordView.of(record,
                record.getQuestionId() == null ? null
                        : questionRepository.findById(record.getQuestionId()).orElse(null),
                mapper);
    }

    @Transactional
    public PracticeSessionView finish(String userId, String sessionId) {
        PracticeSession session = requireSession(userId, sessionId);
        session.finish(); // 幂等：已 FINISHED 不再变更 finishedAt
        sessionRepository.save(session);
        List<PracticeRecordView> records = recordRepository.findBySessionIdOrderByAnsweredAtAsc(sessionId).stream()
                .map(record -> PracticeRecordView.of(record,
                        record.getQuestionId() == null ? null
                                : questionRepository.findById(record.getQuestionId()).orElse(null),
                        mapper))
                .toList();
        return PracticeSessionView.of(session, records, mapper);
    }

    private PracticeSession requireSession(String userId, String sessionId) {
        return sessionRepository.findByIdAndUserId(sessionId, userId)
                .orElseThrow(() -> BusinessException.notFound("SESSION_NOT_FOUND", "刷题会话不存在"));
    }

    private JsonNode unwrapAi(ApiResponse<JsonNode> response) {
        if (response == null || !response.success()) {
            ApiError error = response == null ? null : response.error();
            throw BusinessException.badRequest(error == null ? "AI_UNAVAILABLE" : error.code(),
                    error == null ? "AI 服务返回失败" : error.message());
        }
        return response.data();
    }

    private JsonNode questionToJson(Question question) {
        ObjectNode node = mapper.createObjectNode();
        node.put("questionId", question.getId());
        node.put("title", question.getTitle());
        node.put("content", question.getContent());
        node.put("type", question.getType().name());
        node.put("difficulty", question.getDifficulty().name());
        node.set("tags", mapper.valueToTree(question.tagList()));
        node.put("referenceAnswer", question.getReferenceAnswer());
        return node;
    }

    private JsonNode readTree(String json) {
        try {
            return mapper.readTree(json);
        } catch (Exception e) {
            return null;
        }
    }

    private String textOrNull(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isTextual() && !value.asText().isBlank() ? value.asText() : null;
    }

    private PracticeSessionStatus parseStatus(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return PracticeSessionStatus.valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw BusinessException.badRequest("INVALID_STATUS", "非法的会话状态：" + value);
        }
    }
}
