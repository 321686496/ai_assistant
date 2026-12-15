package com.aiinterview.v2.question.service;

import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.feign.client.CareerInternalClient;
import com.aiinterview.v2.common.feign.client.CareerInternalClient.CareerPositionPayload;
import com.aiinterview.v2.common.feign.client.CareerInternalClient.CareerResumeProfilePayload;
import com.aiinterview.v2.question.entity.Difficulty;
import com.aiinterview.v2.question.entity.Question;
import com.aiinterview.v2.question.entity.QuestionStatus;
import com.aiinterview.v2.question.entity.QuestionType;
import com.aiinterview.v2.question.repository.PracticeRecordRepository;
import com.aiinterview.v2.question.repository.QuestionRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RecommendServiceTest {

    private static final String USER_ID = "u-1";

    private QuestionRepository questionRepository;
    private PracticeRecordRepository practiceRecordRepository;
    private CareerInternalClient careerInternalClient;
    private RecommendService service;
    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        questionRepository = mock(QuestionRepository.class);
        practiceRecordRepository = mock(PracticeRecordRepository.class);
        careerInternalClient = mock(CareerInternalClient.class);
        service = new RecommendService(questionRepository, practiceRecordRepository, careerInternalClient);
        when(practiceRecordRepository.countAnsweredByQuestionId()).thenReturn(List.of());
    }

    private Question question(String id, String category, List<String> tags) {
        return Question.create(id, "admin-1", id, "内容", QuestionType.CONCEPT, category,
                Difficulty.MEDIUM, tags, "", QuestionStatus.PUBLISHED);
    }

    @Test
    void 按职位分析与简历技能标签匹配排序() throws Exception {
        when(questionRepository.findByStatus(QuestionStatus.PUBLISHED)).thenReturn(List.of(
                question("q-front", "前端开发", List.of("Vue")),
                question("q-back", "后端开发", List.of("Java", "并发")),
                question("q-mid", "后端开发", List.of("Java", "Redis", "并发"))));

        CareerPositionPayload position = new CareerPositionPayload("p-1", USER_ID, null, "某公司",
                "Java 后端工程师", "JD", mapper.readTree("""
                {"category":"后端开发","techStack":["Java","Redis"],"focusPoints":["并发"]}"""), "OPEN");
        when(careerInternalClient.position("p-1", USER_ID)).thenReturn(ApiResponse.ok(position));

        CareerResumeProfilePayload resume = new CareerResumeProfilePayload("r-1", USER_ID, 1,
                "简历.pdf", "READY", mapper.readTree("""
                {"skills":[{"name":"Java"},"Redis"]}"""));
        when(careerInternalClient.resumeProfile("r-1", USER_ID)).thenReturn(ApiResponse.ok(resume));

        List<Question> result = service.recommend(USER_ID, "p-1", "r-1", 10);

        assertThat(result).extracting(Question::getId)
                .containsExactly("q-mid", "q-back", "q-front"); // q-mid 命中 3 tag + category；q-back 2 tag；q-front 0 分垫底
    }

    @Test
    void 职位不可用时降级全局热门按作答次数排序() {
        when(questionRepository.findByStatus(QuestionStatus.PUBLISHED)).thenReturn(List.of(
                question("q-cold", "通用", List.of("冷门")),
                question("q-hot", "通用", List.of("热门"))));
        when(careerInternalClient.position("p-1", USER_ID))
                .thenThrow(new RuntimeException("connection refused"));
        when(practiceRecordRepository.countAnsweredByQuestionId())
                .thenReturn(List.<Object[]>of(new Object[]{"q-hot", 7L}));

        List<Question> result = service.recommend(USER_ID, "p-1", null, 10);

        assertThat(result).extracting(Question::getId).containsExactly("q-hot", "q-cold");
    }

    @Test
    void 得分为零的题目按id稳定垫底() throws Exception {
        when(questionRepository.findByStatus(QuestionStatus.PUBLISHED)).thenReturn(List.of(
                question("q-b", "后端开发", List.of("Java")),
                question("q-a", "通用", List.of("无关"))));
        CareerPositionPayload position = new CareerPositionPayload("p-1", USER_ID, null, "某公司",
                "Java 后端", "", mapper.readTree("{\"category\":\"后端开发\",\"techStack\":[\"Java\"]}"), "OPEN");
        when(careerInternalClient.position("p-1", USER_ID)).thenReturn(ApiResponse.ok(position));

        List<Question> result = service.recommend(USER_ID, "p-1", null, 2);

        assertThat(result).extracting(Question::getId).containsExactly("q-b", "q-a"); // 命中在前，0 分垫底
    }

    @Test
    void size超界收敛到1到20() {
        when(questionRepository.findByStatus(QuestionStatus.PUBLISHED)).thenReturn(List.of(
                question("q-1", "通用", List.of())));
        when(careerInternalClient.position(any(), any())).thenReturn(ApiResponse.ok(null));

        assertThat(service.recommend(USER_ID, null, null, 99)).hasSize(1);
        assertThat(service.recommend(USER_ID, null, null, 0)).hasSize(1);
    }
}
