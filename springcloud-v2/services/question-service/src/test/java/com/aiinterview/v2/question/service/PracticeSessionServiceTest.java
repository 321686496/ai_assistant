package com.aiinterview.v2.question.service;

import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.question.entity.GradingMode;
import com.aiinterview.v2.question.dto.AnswerResultView;
import com.aiinterview.v2.question.dto.AnswerSubmitCommand;
import com.aiinterview.v2.question.dto.PracticeRecordView;
import com.aiinterview.v2.question.dto.PracticeSessionCreateCommand;
import com.aiinterview.v2.question.dto.SelfRatingCommand;
import com.aiinterview.v2.question.entity.Difficulty;
import com.aiinterview.v2.question.entity.PracticeRecord;
import com.aiinterview.v2.question.entity.PracticeSession;
import com.aiinterview.v2.question.entity.PracticeSource;
import com.aiinterview.v2.question.entity.Question;
import com.aiinterview.v2.question.entity.QuestionStatus;
import com.aiinterview.v2.question.entity.QuestionType;
import com.aiinterview.v2.question.repository.PracticeRecordRepository;
import com.aiinterview.v2.question.repository.PracticeSessionRepository;
import com.aiinterview.v2.question.repository.QuestionRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 刷题会话闭环单测：创建预记录、来源限制、仅 PUBLISHED 可练、作答批改（成功/降级）、
 * 重复作答与已结束 409、越权 404、自评校验、结束幂等与 AI 题不查题库。
 */
class PracticeSessionServiceTest {

    private static final String USER_ID = "u-1";

    private PracticeSessionRepository sessionRepository;
    private PracticeRecordRepository recordRepository;
    private QuestionRepository questionRepository;
    private RecommendService recommendService;
    private PracticeSessionService service;
    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        sessionRepository = mock(PracticeSessionRepository.class);
        recordRepository = mock(PracticeRecordRepository.class);
        questionRepository = mock(QuestionRepository.class);
        recommendService = mock(RecommendService.class);
        service = new PracticeSessionService(sessionRepository, recordRepository, questionRepository,
                recommendService, mapper);
    }

    private Question bankQuestion(String id) {
        return Question.create(id, "admin-1", "题目 " + id, "内容", QuestionType.CODING, "后端开发",
                Difficulty.MEDIUM, List.of("Java"), "参考答案 " + id, QuestionStatus.PUBLISHED);
    }

    @Test
    void 创建推荐会话并预创建全部作答记录() {
        when(recommendService.recommend(eq(USER_ID), eq("p-1"), eq("r-1"), eq(10)))
                .thenReturn(List.of(bankQuestion("q-1"), bankQuestion("q-2")));

        var view = service.create(USER_ID,
                new PracticeSessionCreateCommand("BANK_RECOMMEND", "p-1", "r-1", null, 10));

        ArgumentCaptor<PracticeSession> sessionCaptor = ArgumentCaptor.forClass(PracticeSession.class);
        verify(sessionRepository).save(sessionCaptor.capture());
        assertThat(sessionCaptor.getValue().getSource()).isEqualTo(PracticeSource.BANK_RECOMMEND);
        assertThat(sessionCaptor.getValue().questionIdList()).containsExactly("q-1", "q-2");
        verify(recordRepository).saveAll(argThat(list -> ((List<PracticeRecord>) list).size() == 2));
        assertThat(view.records()).hasSize(2);
        assertThat(view.records().get(0).referenceAnswer()).isNull(); // 未作答不下发参考答案
        assertThat(view.context().path("positionId").asText()).isEqualTo("p-1");
        assertThat(view.context().path("resumeId").asText()).isEqualTo("r-1");
    }

    @Test
    void aiGenerated来源禁止从会话端点创建() {
        assertThatThrownBy(() -> service.create(USER_ID,
                new PracticeSessionCreateCommand("AI_GENERATED", null, null, null, null)))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo("INVALID_SOURCE"));
    }

    @Test
    void manual自选题目过滤非published且全空时返回400() {
        Question draft = Question.create("q-d", "admin-1", "草稿", "", QuestionType.CONCEPT, "",
                Difficulty.MEDIUM, List.of(), "", QuestionStatus.DRAFT);
        when(questionRepository.findByIdIn(List.of("q-d"))).thenReturn(List.of(draft));

        assertThatThrownBy(() -> service.create(USER_ID,
                new PracticeSessionCreateCommand("MANUAL", null, null, List.of("q-d"), null)))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo("QUESTION_NOT_PRACTICABLE"));
    }

    @Test
    void 立即阅卷先保存答案再进入队列() {
        PracticeSession session = PracticeSession.create("s-1", USER_ID, PracticeSource.BANK_RECOMMEND,
                null, List.of("q-1"));
        PracticeRecord record = PracticeRecord.forBankQuestion("r-1", "s-1", "q-1");
        when(sessionRepository.lockOwnedSession("s-1", USER_ID)).thenReturn(Optional.of(session));
        when(recordRepository.findByIdAndSessionId("r-1", "s-1")).thenReturn(Optional.of(record));
        when(questionRepository.findById("q-1")).thenReturn(Optional.of(bankQuestion("q-1")));

        AnswerResultView result = service.answer(USER_ID, "s-1", new AnswerSubmitCommand("r-1", "我的作答", "rid-1"));
        assertThat(result.feedbackGenerated()).isFalse();
        assertThat(result.error()).isNull();
        assertThat(result.record().userAnswer()).isEqualTo("我的作答");
        assertThat(result.record().gradingStatus()).isEqualTo("QUEUED");
        assertThat(result.record().referenceAnswer()).isEqualTo("参考答案 q-1");
        assertThat(result.record().aiFeedback()).isNull();
        verify(recordRepository).save(record);

        assertThat(service.answer(USER_ID, "s-1", new AnswerSubmitCommand("r-1", "我的作答", "rid-2")))
                .isEqualTo(result);
        verify(recordRepository).save(record);
    }

    @Test
    void 统一阅卷交卷才启动且保留每题答案与顺序() {
        PracticeSession session = PracticeSession.create("s-1", USER_ID, PracticeSource.AI_GENERATED,
                null, List.of(), GradingMode.AFTER_FINISH);
        PracticeRecord first = PracticeRecord.forGeneratedQuestion("r-1", "s-1", "{\"title\":\"第一题\",\"referenceAnswer\":\"正确答案\"}");
        PracticeRecord second = PracticeRecord.forGeneratedQuestion("r-2", "s-1", "{\"title\":\"第二题\"}");
        first.setQuestionOrder(0);
        second.setQuestionOrder(1);
        when(sessionRepository.lockOwnedSession("s-1", USER_ID)).thenReturn(Optional.of(session));
        when(sessionRepository.findByIdAndUserId("s-1", USER_ID)).thenReturn(Optional.of(session));
        when(recordRepository.findByIdAndSessionId("r-1", "s-1")).thenReturn(Optional.of(first));
        when(recordRepository.findBySessionIdOrderByAnsweredAtAsc("s-1")).thenReturn(List.of(second, first));

        var saved = service.answer(USER_ID, "s-1", new AnswerSubmitCommand("r-1", "我的作答", null)).record();
        assertThat(saved.gradingStatus()).isEqualTo("DEFERRED");
        assertThat(saved.referenceAnswer()).isNull();
        assertThat(saved.generatedQuestion().has("referenceAnswer")).isFalse();
        assertThatThrownBy(() -> service.retryGrading(USER_ID, "s-1", "r-1"))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getCode()).isEqualTo("GRADING_DEFERRED"));

        var result = service.finish(USER_ID, "s-1");
        assertThat(result.gradingMode()).isEqualTo("AFTER_FINISH");
        assertThat(result.records()).extracting(PracticeRecordView::gradingStatus).containsExactly("QUEUED", "UNANSWERED");
        assertThat(result.records().getFirst().referenceAnswer()).isEqualTo("正确答案");
        first.attachFeedback("{\"score\":88}");
        var history = service.detail(USER_ID, "s-1");
        assertThat(history.records().getFirst().userAnswer()).isEqualTo("我的作答");
        assertThat(history.records().getFirst().aiFeedback().path("score").asInt()).isEqualTo(88);
        assertThat(service.finish(USER_ID, "s-1").finishedAt()).isEqualTo(result.finishedAt());
    }

    @Test
    void 重复作答与已结束会话返回409() {
        PracticeSession session = PracticeSession.create("s-1", USER_ID, PracticeSource.BANK_RECOMMEND,
                null, List.of("q-1"));
        PracticeRecord answered = PracticeRecord.forBankQuestion("r-1", "s-1", "q-1");
        answered.answer("已答过");
        when(sessionRepository.lockOwnedSession("s-1", USER_ID)).thenReturn(Optional.of(session));
        when(recordRepository.findByIdAndSessionId("r-1", "s-1")).thenReturn(Optional.of(answered));
        assertThatThrownBy(() -> service.answer(USER_ID, "s-1", new AnswerSubmitCommand("r-1", "再次作答", null)))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getStatus()).isEqualTo(409));

        PracticeSession finished = PracticeSession.create("s-2", USER_ID, PracticeSource.MANUAL, null, List.of());
        finished.finish();
        when(sessionRepository.lockOwnedSession("s-2", USER_ID)).thenReturn(Optional.of(finished));
        assertThatThrownBy(() -> service.answer(USER_ID, "s-2", new AnswerSubmitCommand("r-9", "作答", null)))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo("SESSION_FINISHED"));
    }

    @Test
    void 他人会话与记录一律404() {
        when(sessionRepository.findByIdAndUserId("s-1", USER_ID)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.detail(USER_ID, "s-1"))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo("SESSION_NOT_FOUND"));

        PracticeSession session = PracticeSession.create("s-1", USER_ID, PracticeSource.BANK_RECOMMEND, null, List.of());
        when(sessionRepository.lockOwnedSession("s-1", USER_ID)).thenReturn(Optional.of(session));
        when(recordRepository.findByIdAndSessionId("r-other", "s-1")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.applySelfRating(USER_ID, "s-1", "r-other", new SelfRatingCommand("MASTERED")))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo("RECORD_NOT_FOUND"));
    }

    @Test
    void 非法自评返回400且合法自评生效() {
        PracticeSession session = PracticeSession.create("s-1", USER_ID, PracticeSource.BANK_RECOMMEND, null, List.of());
        when(sessionRepository.lockOwnedSession("s-1", USER_ID)).thenReturn(Optional.of(session));
        assertThatThrownBy(() -> service.applySelfRating(USER_ID, "s-1", "r-1", new SelfRatingCommand("OK")))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo("INVALID_SELF_RATING"));

        when(recordRepository.lockRecord("r-1", "s-1"))
                .thenReturn(Optional.of(PracticeRecord.forBankQuestion("r-1", "s-1", "q-1")));
        when(questionRepository.findById("q-1")).thenReturn(Optional.of(bankQuestion("q-1")));
        PracticeRecordView view = service.applySelfRating(USER_ID, "s-1", "r-1", new SelfRatingCommand("fuzzy"));
        assertThat(view.selfRating()).isEqualTo("FUZZY");
    }

    @Test
    void 结束会话幂等且AI题记录不触发题库查询() {
        PracticeSession session = PracticeSession.create("s-1", USER_ID, PracticeSource.AI_GENERATED,
                "{\"requestId\":\"rid\"}", List.of());
        when(sessionRepository.lockOwnedSession("s-1", USER_ID)).thenReturn(Optional.of(session));
        when(recordRepository.findBySessionIdOrderByAnsweredAtAsc("s-1"))
                .thenReturn(List.of(PracticeRecord.forGeneratedQuestion("r-1", "s-1",
                        "{\"title\":\"AI 题\",\"content\":\"描述\",\"type\":\"CODING\",\"difficulty\":\"HARD\",\"tags\":[\"Redis\"],\"referenceAnswer\":\"要点\"}")));

        var view = service.finish(USER_ID, "s-1");
        assertThat(view.status()).isEqualTo("FINISHED");
        assertThat(view.finishedAt()).isNotNull();
        assertThat(view.records().get(0).title()).isEqualTo("AI 题");
        verify(questionRepository, never()).findById(any());
    }
}
