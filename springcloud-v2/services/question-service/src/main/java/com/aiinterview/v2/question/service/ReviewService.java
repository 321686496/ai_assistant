package com.aiinterview.v2.question.service;

import com.aiinterview.v2.question.dto.PracticeRecordView;
import com.aiinterview.v2.question.dto.ReviewView;
import com.aiinterview.v2.question.entity.PracticeRecord;
import com.aiinterview.v2.question.entity.PracticeSession;
import com.aiinterview.v2.question.entity.PracticeSource;
import com.aiinterview.v2.question.entity.Question;
import com.aiinterview.v2.question.entity.SelfRating;
import com.aiinterview.v2.question.repository.PracticeRecordRepository;
import com.aiinterview.v2.question.repository.PracticeSessionRepository;
import com.aiinterview.v2.question.repository.QuestionRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 复盘统计：错题本（FUZZY/FAILED，可重练——前端拿题面开新会话）、各 category 正确率（题库题）、
 * 按 source 溯源（会话来源聚合）、薄弱标签（错题 tags 频次 top5，规则式聚合，非 AI 调用）。
 */
@Service
public class ReviewService {

    static final int DEFAULT_WRONG_LIMIT = 50;
    static final int MAX_WRONG_LIMIT = 200;
    private static final int MAX_WEAK_TAGS = 5;

    private final PracticeSessionRepository sessionRepository;
    private final PracticeRecordRepository recordRepository;
    private final QuestionRepository questionRepository;
    private final ObjectMapper mapper;

    public ReviewService(PracticeSessionRepository sessionRepository,
                         PracticeRecordRepository recordRepository,
                         QuestionRepository questionRepository,
                         ObjectMapper mapper) {
        this.sessionRepository = sessionRepository;
        this.recordRepository = recordRepository;
        this.questionRepository = questionRepository;
        this.mapper = mapper;
    }

    @Transactional(readOnly = true)
    public ReviewView review(String userId, String source, int limit) {
        PracticeSource sourceFilter = PracticeSource.parseOrDefault(source, null);
        List<PracticeSession> sessions = sessionRepository.findByUserIdOrderByCreatedAtDesc(userId).stream()
                .filter(session -> sourceFilter == null || session.getSource() == sourceFilter)
                .toList();
        if (sessions.isEmpty()) {
            return new ReviewView(List.of(), List.of(), List.of(), List.of());
        }
        List<String> sessionIds = sessions.stream().map(PracticeSession::getId).toList();
        Map<String, PracticeSource> sessionSource = sessions.stream()
                .collect(Collectors.toMap(PracticeSession::getId, PracticeSession::getSource, (a, b) -> a));
        // 仓储已按 answeredAt 倒序返回，错题本直接沿用该顺序截断
        List<PracticeRecord> records = recordRepository.findBySessionIdInOrderByAnsweredAtDesc(sessionIds);
        Map<String, Question> questions = loadQuestions(records);

        int wrongLimit = Math.min(Math.max(limit <= 0 ? DEFAULT_WRONG_LIMIT : limit, 1), MAX_WRONG_LIMIT);
        List<PracticeRecordView> wrongRecords = records.stream()
                .filter(record -> record.getSelfRating() == SelfRating.FUZZY
                        || record.getSelfRating() == SelfRating.FAILED)
                .limit(wrongLimit)
                .map(record -> PracticeRecordView.of(record, questionOf(record, questions), mapper))
                .toList();

        return new ReviewView(wrongRecords,
                buildCategoryAccuracy(records, questions),
                buildSourceBreakdown(records, sessionSource),
                buildWeakTags(records, questions));
    }

    /** 正确率口径：仅题库题 + 已自评 record（total=已自评数，mastered=MASTERED 数，accuracy 为 0~1 两位小数）。 */
    private List<ReviewView.CategoryAccuracy> buildCategoryAccuracy(List<PracticeRecord> records,
                                                                    Map<String, Question> questions) {
        Map<String, List<PracticeRecord>> grouped = new LinkedHashMap<>();
        for (PracticeRecord record : records) {
            if (record.getSelfRating() == null || record.getQuestionId() == null) {
                continue;
            }
            Question question = questions.get(record.getQuestionId());
            if (question == null) {
                continue;
            }
            grouped.computeIfAbsent(question.getCategory(), key -> new ArrayList<>()).add(record);
        }
        return grouped.entrySet().stream().map(entry -> {
            long total = entry.getValue().size();
            long mastered = entry.getValue().stream()
                    .filter(record -> record.getSelfRating() == SelfRating.MASTERED).count();
            double accuracy = total == 0 ? 0 : Math.round((double) mastered / total * 100) / 100.0;
            return new ReviewView.CategoryAccuracy(
                    entry.getKey() == null || entry.getKey().isBlank() ? "未分类" : entry.getKey(),
                    total, mastered, accuracy);
        }).toList();
    }

    private List<ReviewView.SourceBreakdown> buildSourceBreakdown(List<PracticeRecord> records,
                                                                 Map<String, PracticeSource> sessionSource) {
        Map<PracticeSource, List<PracticeRecord>> grouped = new EnumMap<>(PracticeSource.class);
        for (PracticeRecord record : records) {
            if (record.getSelfRating() == null) {
                continue;
            }
            PracticeSource source = sessionSource.get(record.getSessionId());
            if (source == null) {
                continue;
            }
            grouped.computeIfAbsent(source, key -> new ArrayList<>()).add(record);
        }
        return grouped.entrySet().stream().map(entry -> new ReviewView.SourceBreakdown(
                entry.getKey().name(),
                entry.getValue().size(),
                entry.getValue().stream().filter(record -> record.getSelfRating() == SelfRating.MASTERED).count(),
                entry.getValue().stream().filter(record -> record.getSelfRating() == SelfRating.FUZZY).count(),
                entry.getValue().stream().filter(record -> record.getSelfRating() == SelfRating.FAILED).count())).toList();
    }

    /** 薄弱标签：错题（FUZZY/FAILED）的 tags 频次 top5；AI 题取 generatedQuestionJson.tags。 */
    private List<ReviewView.WeakTag> buildWeakTags(List<PracticeRecord> records, Map<String, Question> questions) {
        Map<String, Long> counts = new LinkedHashMap<>();
        for (PracticeRecord record : records) {
            if (record.getSelfRating() != SelfRating.FUZZY && record.getSelfRating() != SelfRating.FAILED) {
                continue;
            }
            for (String tag : tagsOf(record, questions)) {
                counts.merge(tag, 1L, Long::sum);
            }
        }
        return counts.entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed())
                .limit(MAX_WEAK_TAGS)
                .map(entry -> new ReviewView.WeakTag(entry.getKey(), entry.getValue()))
                .toList();
    }

    /** 题库题取实体；AI 题 questionId 为空（Map.of 不接受 null 键，需显式短路）。 */
    private Question questionOf(PracticeRecord record, Map<String, Question> questions) {
        String questionId = record.getQuestionId();
        return questionId == null ? null : questions.get(questionId);
    }

    private List<String> tagsOf(PracticeRecord record, Map<String, Question> questions) {
        if (record.getQuestionId() != null) {
            Question question = questions.get(record.getQuestionId());
            return question == null ? List.of() : question.tagList();
        }
        if (record.getGeneratedQuestionJson() != null) {
            try {
                JsonNode generated = mapper.readTree(record.getGeneratedQuestionJson());
                return PracticeRecordView.stringList(generated.path("tags"));
            } catch (Exception e) {
                return List.of();
            }
        }
        return List.of();
    }

    private Map<String, Question> loadQuestions(List<PracticeRecord> records) {
        Set<String> ids = records.stream()
                .map(PracticeRecord::getQuestionId)
                .filter(id -> id != null && !id.isBlank())
                .collect(Collectors.toSet());
        if (ids.isEmpty()) {
            return Map.of();
        }
        return questionRepository.findByIdIn(ids).stream()
                .collect(Collectors.toMap(Question::getId, question -> question, (a, b) -> a));
    }
}
