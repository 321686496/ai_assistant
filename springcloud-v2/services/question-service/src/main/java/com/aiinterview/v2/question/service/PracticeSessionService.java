package com.aiinterview.v2.question.service;

import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.question.dto.AnswerResultView;
import com.aiinterview.v2.question.dto.AnswerSubmitCommand;
import com.aiinterview.v2.question.dto.PracticeRecordView;
import com.aiinterview.v2.question.dto.PracticeSessionCreateCommand;
import com.aiinterview.v2.question.dto.PracticeSessionView;
import com.aiinterview.v2.question.dto.SelfRatingCommand;
import com.aiinterview.v2.question.entity.GradingMode;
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
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Service
public class PracticeSessionService {
    private static final int DEFAULT_PAGE_SIZE = 10;
    private static final int MAX_PAGE_SIZE = 50;

    private final PracticeSessionRepository sessionRepository;
    private final PracticeRecordRepository recordRepository;
    private final QuestionRepository questionRepository;
    private final RecommendService recommendService;
    private final ObjectMapper mapper;

    public PracticeSessionService(PracticeSessionRepository sessionRepository,
                                  PracticeRecordRepository recordRepository,
                                  QuestionRepository questionRepository,
                                  RecommendService recommendService, ObjectMapper mapper) {
        this.sessionRepository = sessionRepository;
        this.recordRepository = recordRepository;
        this.questionRepository = questionRepository;
        this.recommendService = recommendService;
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
        if (command.positionId() != null && !command.positionId().isBlank()) context.put("positionId", command.positionId());
        if (command.resumeId() != null && !command.resumeId().isBlank()) context.put("resumeId", command.resumeId());
        PracticeSession session = PracticeSession.create(UUID.randomUUID().toString(), userId, source,
                context.isEmpty() ? null : context.toString(), questions.stream().map(Question::getId).toList(),
                command.gradingMode());
        sessionRepository.save(session);

        List<PracticeRecord> records = new ArrayList<>();
        List<PracticeRecordView> views = new ArrayList<>();
        for (Question question : questions) {
            PracticeRecord record = PracticeRecord.forBankQuestion(UUID.randomUUID().toString(), session.getId(), question.getId());
            record.setQuestionOrder(records.size());
            record.snapshotQuestion(questionToJson(question).toString());
            records.add(record);
            views.add(view(session, record));
        }
        recordRepository.saveAll(records);
        return PracticeSessionView.of(session, views, mapper);
    }

    @Transactional(readOnly = true)
    public List<PracticeSessionView> list(String userId, String status, int page, int size) {
        int safeSize = Math.min(Math.max(size <= 0 ? DEFAULT_PAGE_SIZE : size, 1), MAX_PAGE_SIZE);
        PageRequest pageRequest = PageRequest.of(Math.max(page, 0), safeSize,
                Sort.by(Sort.Direction.DESC, "createdAt", "id"));
        PracticeSessionStatus filter = parseStatus(status);
        Page<PracticeSession> result = filter == null
                ? sessionRepository.findByUserId(userId, pageRequest)
                : sessionRepository.findByUserIdAndStatus(userId, filter, pageRequest);
        return result.getContent().stream().map(session -> PracticeSessionView.of(session, mapper)).toList();
    }

    @Transactional(readOnly = true)
    public PracticeSessionView detail(String userId, String sessionId) {
        var session = sessionRepository.findByIdAndUserId(sessionId, userId)
                .orElseThrow(() -> BusinessException.notFound("SESSION_NOT_FOUND", "刷题会话不存在"));
        return withRecords(session, loadRecords(session));
    }

    @Transactional
    public AnswerResultView answer(String userId, String sessionId, AnswerSubmitCommand command) {
        PracticeSession session = lockSession(userId, sessionId);
        if (!session.isOngoing()) {
            throw BusinessException.conflict("SESSION_FINISHED", "刷题会话已结束，不能再作答");
        }
        PracticeRecord record = requireRecord(sessionId, command.recordId());
        if (record.isAnswered() && record.getUserAnswer().equals(command.userAnswer())) {
            var saved = view(session, record);
            return new AnswerResultView(saved, saved.aiFeedback() != null, null);
        }
        if (record.isAnswered()) {
            throw BusinessException.conflict("RECORD_ANSWERED", "该题已作答，不能修改原答案");
        }
        ensureQuestionSnapshot(record);
        record.answer(command.userAnswer());
        if (session.getGradingMode() == GradingMode.AFTER_FINISH) record.deferGrading();
        else record.queueGrading();
        recordRepository.save(record);
        return new AnswerResultView(view(session, record), false, null);
    }

    @Transactional
    public PracticeRecordView retryGrading(String userId, String sessionId, String recordId) {
        PracticeSession session = lockSession(userId, sessionId);
        PracticeRecord record = requireRecord(sessionId, recordId);
        if (!record.isAnswered()) throw BusinessException.conflict("RECORD_UNANSWERED", "该题尚未作答");
        if (session.isOngoing() && session.getGradingMode() == GradingMode.AFTER_FINISH) {
            throw BusinessException.conflict("GRADING_DEFERRED", "本轮将在交卷后统一阅卷");
        }
        PracticeRecordView existing = view(session, record);
        if ("FAILED".equals(existing.gradingStatus()) || "NOT_GRADED".equals(existing.gradingStatus())) {
            ensureQuestionSnapshot(record);
            record.queueGrading();
            recordRepository.save(record);
            return view(session, record);
        }
        return existing;
    }

    @Transactional
    public PracticeRecordView applySelfRating(String userId, String sessionId, String recordId, SelfRatingCommand command) {
        PracticeSession session = lockSession(userId, sessionId);
        SelfRating rating = SelfRating.parse(command.selfRating());
        if (rating == null) {
            throw BusinessException.badRequest("INVALID_SELF_RATING", "自评必须为 MASTERED / FUZZY / FAILED 之一");
        }
        PracticeRecord record = recordRepository.lockRecord(recordId, sessionId)
                .orElseThrow(() -> BusinessException.notFound("RECORD_NOT_FOUND", "作答记录不存在"));
        record.applySelfRating(rating);
        return view(session, record);
    }

    @Transactional
    public PracticeSessionView finish(String userId, String sessionId) {
        PracticeSession session = lockSession(userId, sessionId);
        List<PracticeRecord> records = loadRecords(session);
        if (session.isOngoing()) {
            session.finish();
            records.stream().filter(record -> "DEFERRED".equals(record.getGradingStatus()))
                    .forEach(PracticeRecord::queueGrading);
        }
        return withRecords(session, records);
    }

    private PracticeRecord requireRecord(String sessionId, String recordId) {
        return recordRepository.findByIdAndSessionId(recordId, sessionId)
                .orElseThrow(() -> BusinessException.notFound("RECORD_NOT_FOUND", "作答记录不存在"));
    }

    private PracticeSession lockSession(String userId, String sessionId) {
        return sessionRepository.lockOwnedSession(sessionId, userId)
                .orElseThrow(() -> BusinessException.notFound("SESSION_NOT_FOUND", "刷题会话不存在"));
    }

    private List<PracticeRecord> loadRecords(PracticeSession session) {
        var bankOrder = new HashMap<String, Integer>();
        for (String questionId : session.questionIdList()) bankOrder.putIfAbsent(questionId, bankOrder.size());
        return recordRepository.findBySessionIdOrderByAnsweredAtAsc(session.getId()).stream()
                .sorted(Comparator.comparingInt((PracticeRecord record) -> record.getQuestionOrder() != null
                                ? record.getQuestionOrder() : bankOrder.getOrDefault(record.getQuestionId(), Integer.MAX_VALUE))
                        .thenComparing(PracticeRecord::getAnsweredAt, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(PracticeRecord::getId))
                .toList();
    }

    private PracticeSessionView withRecords(PracticeSession session, List<PracticeRecord> records) {
        return PracticeSessionView.of(session, records.stream().map(record -> view(session, record)).toList(), mapper);
    }

    private PracticeRecordView view(PracticeSession session, PracticeRecord record) {
        return PracticeRecordView.of(record, lookupLegacyQuestion(record), mapper,
                !session.isOngoing() || (session.getGradingMode() == GradingMode.IMMEDIATE && record.isAnswered()));
    }

    private Question lookupLegacyQuestion(PracticeRecord record) {
        if (record.getGeneratedQuestionJson() != null || record.getQuestionSnapshotJson() != null || record.getQuestionId() == null) return null;
        return questionRepository.findById(record.getQuestionId()).orElse(null);
    }

    private void ensureQuestionSnapshot(PracticeRecord record) {
        if (record.getGeneratedQuestionJson() != null || record.getQuestionSnapshotJson() != null) return;
        Question question = lookupLegacyQuestion(record);
        if (question == null) throw BusinessException.notFound("QUESTION_NOT_FOUND", "题目已删除，无法阅卷");
        record.snapshotQuestion(questionToJson(question).toString());
    }

    private ObjectNode questionToJson(Question question) {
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

    private PracticeSessionStatus parseStatus(String value) {
        if (value == null || value.isBlank()) return null;
        try {
            return PracticeSessionStatus.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw BusinessException.badRequest("INVALID_STATUS", "非法的会话状态：" + value);
        }
    }
}
