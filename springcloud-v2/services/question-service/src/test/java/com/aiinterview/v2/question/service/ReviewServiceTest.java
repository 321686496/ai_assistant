package com.aiinterview.v2.question.service;

import com.aiinterview.v2.question.dto.PracticeRecordView;
import com.aiinterview.v2.question.dto.ReviewView;
import com.aiinterview.v2.question.entity.Difficulty;
import com.aiinterview.v2.question.entity.PracticeRecord;
import com.aiinterview.v2.question.entity.PracticeSession;
import com.aiinterview.v2.question.entity.PracticeSource;
import com.aiinterview.v2.question.entity.Question;
import com.aiinterview.v2.question.entity.QuestionStatus;
import com.aiinterview.v2.question.entity.QuestionType;
import com.aiinterview.v2.question.entity.SelfRating;
import com.aiinterview.v2.question.repository.PracticeRecordRepository;
import com.aiinterview.v2.question.repository.PracticeSessionRepository;
import com.aiinterview.v2.question.repository.QuestionRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 复盘统计聚合口径测试：错题本（FUZZY/FAILED）、category 正确率（仅题库题 + 已自评）、
 * source 溯源（按会话来源聚合已自评 record）、薄弱标签（错题标签频次 top5）。
 */
class ReviewServiceTest {

    private static final String USER_ID = "u-1";

    private PracticeSessionRepository sessionRepository;
    private PracticeRecordRepository recordRepository;
    private QuestionRepository questionRepository;
    private ReviewService service;
    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        sessionRepository = mock(PracticeSessionRepository.class);
        recordRepository = mock(PracticeRecordRepository.class);
        questionRepository = mock(QuestionRepository.class);
        service = new ReviewService(sessionRepository, recordRepository, questionRepository, mapper);
    }

    private Question bankQuestion(String id, String category, List<String> tags) {
        return Question.create(id, "admin-1", "题目 " + id, "内容", QuestionType.CODING, category,
                Difficulty.MEDIUM, tags, "", QuestionStatus.PUBLISHED);
    }

    @Test
    void 聚合错题本分类正确率来源分布与薄弱标签() {
        PracticeSession bankSession = PracticeSession.create("s-1", USER_ID, PracticeSource.BANK_RECOMMEND, null, List.of());
        PracticeSession aiSession = PracticeSession.create("s-2", USER_ID, PracticeSource.AI_GENERATED,
                "{\"requestId\":\"rid\"}", List.of());
        when(sessionRepository.findByUserIdOrderByCreatedAtDesc(USER_ID)).thenReturn(List.of(bankSession, aiSession));
        when(recordRepository.findBySessionIdInOrderByAnsweredAtDesc(List.of("s-1", "s-2")))
                .thenReturn(List.of(
                        wrongRecord("r-1", "s-1", "q-1", SelfRating.FUZZY),
                        wrongRecord("r-2", "s-1", "q-2", SelfRating.FAILED),
                        selfRated("r-3", "s-1", "q-1", SelfRating.MASTERED),
                        wrongRecord("r-4", "s-2", null, SelfRating.FAILED),   // AI 题，不进 category 统计
                        PracticeRecord.forBankQuestion("r-5", "s-1", "q-3"), // 未自评，不进任何统计
                        wrongRecord("r-6", "s-1", "q-1", SelfRating.FAILED)));
        when(questionRepository.findByIdIn(any()))
                .thenAnswer(invocation -> List.of(
                        bankQuestion("q-1", "后端开发", List.of("Java", "Redis")),
                        bankQuestion("q-2", "数据库", List.of("MySQL"))));

        ReviewView view = service.review(USER_ID, null, 50);

        // 错题本：r-1/r-2/r-4/r-6（FUZZY 与 FAILED 均计入），顺序沿用仓储的 answeredAt 倒序
        assertThat(view.wrongRecords()).hasSize(4);
        assertThat(view.wrongRecords()).extracting("id").containsExactly("r-1", "r-2", "r-4", "r-6");
        assertThat(view.wrongRecords()).allMatch(ReviewServiceTest::isWrong);
        assertThat(view.categoryAccuracy()).hasSize(2);
        ReviewView.CategoryAccuracy backend = view.categoryAccuracy().stream()
                .filter(c -> c.category().equals("后端开发")).findFirst().orElseThrow();
        assertThat(backend.total()).isEqualTo(3);   // q-1 的 r-1/r-3/r-6（已自评）
        assertThat(backend.mastered()).isEqualTo(1);
        assertThat(backend.accuracy()).isEqualTo(0.33);
        ReviewView.CategoryAccuracy db = view.categoryAccuracy().stream()
                .filter(c -> c.category().equals("数据库")).findFirst().orElseThrow();
        assertThat(db.total()).isEqualTo(1);
        assertThat(db.mastered()).isEqualTo(0);
        assertThat(db.accuracy()).isEqualTo(0.0);
        ReviewView.SourceBreakdown aiBreakdown = view.sourceBreakdown().stream()
                .filter(s -> s.source().equals("AI_GENERATED")).findFirst().orElseThrow();
        assertThat(aiBreakdown.total()).isEqualTo(1);
        assertThat(aiBreakdown.failed()).isEqualTo(1);
        ReviewView.SourceBreakdown bankBreakdown = view.sourceBreakdown().stream()
                .filter(s -> s.source().equals("BANK_RECOMMEND")).findFirst().orElseThrow();
        assertThat(bankBreakdown.total()).isEqualTo(4);   // r-1/r-2/r-3/r-6（未自评的 r-5 不计）
        assertThat(bankBreakdown.mastered()).isEqualTo(1);
        assertThat(bankBreakdown.fuzzy()).isEqualTo(1);
        assertThat(bankBreakdown.failed()).isEqualTo(2);
        // 错题标签频次：Redis 出现在 r-1/r-6/r-4，Java 在 r-1/r-6，MySQL 在 r-2
        assertThat(view.weakTags().get(0).tag()).isEqualTo("Redis");
        assertThat(view.weakTags().get(0).count()).isEqualTo(3);
        assertThat(view.weakTags().get(1).tag()).isEqualTo("Java");
        assertThat(view.weakTags().get(1).count()).isEqualTo(2);
        assertThat(view.weakTags()).hasSize(3);
    }

    @Test
    void source过滤只聚合对应会话() {
        PracticeSession aiSession = PracticeSession.create("s-2", USER_ID, PracticeSource.AI_GENERATED, null, List.of());
        when(sessionRepository.findByUserIdOrderByCreatedAtDesc(USER_ID)).thenReturn(List.of(aiSession));
        when(recordRepository.findBySessionIdInOrderByAnsweredAtDesc(List.of("s-2")))
                .thenReturn(List.of(wrongRecord("r-4", "s-2", null, SelfRating.FAILED)));

        ReviewView view = service.review(USER_ID, "ai_generated", 50);

        assertThat(view.wrongRecords()).hasSize(1);
        assertThat(view.categoryAccuracy()).isEmpty(); // AI 题不进 category 统计
        assertThat(view.sourceBreakdown()).hasSize(1);
        assertThat(view.sourceBreakdown().get(0).source()).isEqualTo("AI_GENERATED");
    }

    @Test
    void 无会话时返回空聚合() {
        when(sessionRepository.findByUserIdOrderByCreatedAtDesc(USER_ID)).thenReturn(List.of());
        ReviewView view = service.review(USER_ID, null, 0);
        assertThat(view.wrongRecords()).isEmpty();
        assertThat(view.categoryAccuracy()).isEmpty();
        assertThat(view.sourceBreakdown()).isEmpty();
        assertThat(view.weakTags()).isEmpty();
    }

    private PracticeRecord wrongRecord(String id, String sessionId, String questionId, SelfRating rating) {
        PracticeRecord record = questionId == null
                ? PracticeRecord.forGeneratedQuestion(id, sessionId,
                        "{\"title\":\"AI 题\",\"tags\":[\"Redis\"]}")
                : PracticeRecord.forBankQuestion(id, sessionId, questionId);
        record.answer("作答 " + id);
        record.applySelfRating(rating);
        return record;
    }

    private PracticeRecord selfRated(String id, String sessionId, String questionId, SelfRating rating) {
        PracticeRecord record = PracticeRecord.forBankQuestion(id, sessionId, questionId);
        record.answer("作答 " + id);
        record.applySelfRating(rating);
        return record;
    }

    /** 错题本成员断言：只允许 FUZZY / FAILED 自评进入。 */
    private static boolean isWrong(PracticeRecordView view) {
        return "FUZZY".equals(view.selfRating()) || "FAILED".equals(view.selfRating());
    }
}
