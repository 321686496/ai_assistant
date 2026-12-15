package com.aiinterview.v2.question.service;

import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.common.feign.client.CareerInternalClient;
import com.aiinterview.v2.common.quota.QuotaKeys;
import com.aiinterview.v2.question.dto.AiGenerateCommand;
import com.aiinterview.v2.question.dto.AiGenerateView;
import com.aiinterview.v2.question.entity.PracticeRecord;
import com.aiinterview.v2.question.entity.PracticeSession;
import com.aiinterview.v2.question.entity.PracticeSource;
import com.aiinterview.v2.question.entity.Question;
import com.aiinterview.v2.question.entity.QuestionSource;
import com.aiinterview.v2.question.entity.QuestionStatus;
import com.aiinterview.v2.question.repository.PracticeRecordRepository;
import com.aiinterview.v2.question.repository.PracticeSessionRepository;
import com.aiinterview.v2.question.repository.QuestionRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import feign.FeignException;
import feign.Request;
import feign.Response;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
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
 * AI 生题与采纳单测：锁定溯源硬约束（生题只写 PracticeRecord.generatedQuestionJson，绝不写 Question 表）、
 * 生题失败不创建会话（配额已在网关内退款）、配额 402 冒泡、采纳入库为 AI_ADOPTED/PUBLISHED 且重复采纳幂等、
 * 非 AI 题 400 与他人记录 404。
 */
class AiGenerateServiceTest {

    private static final String USER_ID = "u-1";

    private PracticeSessionRepository sessionRepository;
    private PracticeRecordRepository recordRepository;
    private QuestionRepository questionRepository;
    private CareerInternalClient careerInternalClient;
    private QuestionAiGateway aiGateway;
    private com.aiinterview.v2.common.feign.client.AiQuestionsClient aiQuestionsClient;
    private AiGenerateService service;
    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        sessionRepository = mock(PracticeSessionRepository.class);
        recordRepository = mock(PracticeRecordRepository.class);
        questionRepository = mock(QuestionRepository.class);
        careerInternalClient = mock(CareerInternalClient.class);
        aiGateway = mock(QuestionAiGateway.class);
        aiQuestionsClient = mock(com.aiinterview.v2.common.feign.client.AiQuestionsClient.class);
        service = new AiGenerateService(sessionRepository, recordRepository, questionRepository,
                careerInternalClient, aiGateway, aiQuestionsClient, mapper);
    }

    @Test
    void 生题成功创建AI会话与预创建记录且不写题库() throws Exception {
        String questionSet = """
                {"generated":true,"questions":[
                  {"title":"设计短链服务","content":"给出架构","type":"SYSTEM_DESIGN","difficulty":"HARD","tags":["系统设计"],"referenceAnswer":"要点"},
                  {"title":"HashMap 原理","content":"描述底层结构","type":"CODING","difficulty":"MEDIUM","tags":["Java"],"referenceAnswer":"要点"}
                ]}""";
        when(aiGateway.call(eq(USER_ID), eq(QuotaKeys.AI_QUESTION_GEN), eq("ai-generate"), eq("rid-1"),
                any(), any()))
                .thenReturn(new QuestionAiGateway.AiCallResult(true, mapper.readTree(questionSet), null));
        when(careerInternalClient.position("p-1", USER_ID))
                .thenThrow(feignError(503, "{}"));  // 预取失败宽容降级，不阻塞生题

        AiGenerateView view = service.generate(USER_ID,
                new AiGenerateCommand("p-1", null, 2, List.of("CODING"), "rid-1"));

        assertThat(view.generated()).isTrue();
        assertThat(view.sessionId()).isNotBlank();
        assertThat(view.records()).hasSize(2);
        assertThat(view.records().get(0).generatedQuestion()).isNotNull();
        verify(questionRepository, never()).save(any());  // AI 题永不入题库
        ArgumentCaptor<PracticeSession> sessionCaptor = ArgumentCaptor.forClass(PracticeSession.class);
        verify(sessionRepository).save(sessionCaptor.capture());
        assertThat(sessionCaptor.getValue().getSource()).isEqualTo(PracticeSource.AI_GENERATED);
        assertThat(sessionCaptor.getValue().getContextJson()).contains("\"requestId\":\"rid-1\"");
        verify(recordRepository).saveAll(argThat(list -> ((List<PracticeRecord>) list).size() == 2));
    }

    @Test
    void 配额不足402冒泡且不创建会话() {
        when(aiGateway.call(eq(USER_ID), eq(QuotaKeys.AI_QUESTION_GEN), eq("ai-generate"), any(),
                any(), any()))
                .thenThrow(BusinessException.paymentRequired("INSUFFICIENT_QUOTA", "可用额度不足"));

        assertThatThrownBy(() -> service.generate(USER_ID, new AiGenerateCommand(null, null, 5, null, "rid-2")))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getStatus()).isEqualTo(402));
        verify(sessionRepository, never()).save(any());
    }

    @Test
    void AI失败返回generatedFalse且无会话() {
        when(aiGateway.call(eq(USER_ID), eq(QuotaKeys.AI_QUESTION_GEN), eq("ai-generate"), any(),
                any(), any()))
                .thenReturn(new QuestionAiGateway.AiCallResult(false, null, "AI 服务暂不可用，可稍后重试"));

        AiGenerateView view = service.generate(USER_ID, new AiGenerateCommand(null, null, null, null, null));

        assertThat(view.generated()).isFalse();
        assertThat(view.error()).isNotBlank();
        assertThat(view.sessionId()).isNull();
        assertThat(view.records()).isEmpty();
        verify(sessionRepository, never()).save(any());
    }

    @Test
    void 采纳成功入库为AI_ADOPTED且直接发布并回写记录() throws Exception {
        PracticeSession session = PracticeSession.create("s-1", USER_ID, PracticeSource.AI_GENERATED,
                "{\"requestId\":\"rid\"}", List.of());
        PracticeRecord record = PracticeRecord.forGeneratedQuestion("r-1", "s-1",
                "{\"title\":\"AI 题\",\"content\":\"描述\",\"type\":\"CODING\",\"tags\":[\"Redis\"],\"referenceAnswer\":\"要点\"}");
        when(recordRepository.findById("r-1")).thenReturn(Optional.of(record));
        when(sessionRepository.findById("s-1")).thenReturn(Optional.of(session));

        Question adopted = service.adopt(USER_ID, "r-1");

        assertThat(adopted.getSource()).isEqualTo(QuestionSource.AI_ADOPTED);
        assertThat(adopted.getStatus()).isEqualTo(QuestionStatus.PUBLISHED);
        assertThat(adopted.getCreatedBy()).isEqualTo(USER_ID);
        assertThat(record.isAdopted()).isTrue();
        verify(questionRepository).save(any(Question.class));
        verify(recordRepository).save(record);
    }

    @Test
    void 重复采纳幂等返回已有题目() {
        PracticeSession session = PracticeSession.create("s-1", USER_ID, PracticeSource.AI_GENERATED, null, List.of());
        PracticeRecord record = PracticeRecord.forGeneratedQuestion("r-1", "s-1", "{\"title\":\"AI 题\"}");
        record.markAdopted("q-exist");
        Question existing = Question.adopt("q-exist", USER_ID, "AI 题", "描述",
                com.aiinterview.v2.question.entity.QuestionType.CODING, List.of(), "要点");
        when(recordRepository.findById("r-1")).thenReturn(Optional.of(record));
        when(sessionRepository.findById("s-1")).thenReturn(Optional.of(session));
        when(questionRepository.findById("q-exist")).thenReturn(Optional.of(existing));

        Question result = service.adopt(USER_ID, "r-1");

        assertThat(result.getId()).isEqualTo("q-exist");
        verify(questionRepository, never()).save(any());  // 幂等：不重复建题
    }

    @Test
    void 非AI题与他人的记录分别400与404() {
        PracticeRecord bankRecord = PracticeRecord.forBankQuestion("r-2", "s-2", "q-1");
        when(recordRepository.findById("r-2")).thenReturn(Optional.of(bankRecord));
        when(sessionRepository.findById("s-2")).thenReturn(Optional.of(
                PracticeSession.create("s-2", USER_ID, PracticeSource.MANUAL, null, List.of("q-1"))));
        assertThatThrownBy(() -> service.adopt(USER_ID, "r-2"))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo("NOT_AI_QUESTION"));

        when(recordRepository.findById("r-3")).thenReturn(Optional.of(
                PracticeRecord.forGeneratedQuestion("r-3", "s-3", "{\"title\":\"别人的 AI 题\"}")));
        when(sessionRepository.findById("s-3")).thenReturn(Optional.of(
                PracticeSession.create("s-3", "u-other", PracticeSource.AI_GENERATED, null, List.of())));
        assertThatThrownBy(() -> service.adopt(USER_ID, "r-3"))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo("RECORD_NOT_FOUND"));
    }

    private FeignException feignError(int status, String body) {
        Request request = Request.create(Request.HttpMethod.GET, "/internal/career/positions/p-1",
                Map.of(), null, StandardCharsets.UTF_8);
        return FeignException.errorStatus("careerCall", Response.builder()
                .status(status)
                .reason("error")
                .request(request)
                .body(body, StandardCharsets.UTF_8)
                .build());
    }
}
