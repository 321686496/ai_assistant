package com.aiinterview.v2.interview.service;

import com.aiinterview.v2.interview.entity.Interview;
import com.aiinterview.v2.interview.repository.AnswerRepository;
import com.aiinterview.v2.interview.repository.InterviewRepository;
import com.aiinterview.v2.interview.repository.UtteranceRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** JD_DRIVEN 来源追加：追加语义（区别于 recordQuestionSources 的幂等跳过）、type 去重、no-op 条件。 */
class InterviewCareerSourcesTest {

    private final InterviewService service = new InterviewService(
            Mockito.mock(InterviewRepository.class), Mockito.mock(UtteranceRepository.class),
            Mockito.mock(AnswerRepository.class), Mockito.mock(QuotaGateway.class),
            Mockito.mock(ReportGateway.class), new ObjectMapper(), "./data/audio");

    @Test
    void 未记录来源时追加JD_DRIVEN() {
        Interview interview = Interview.start("i-1", "u-1", "模拟面试", "s-1", "app-1", "round-1");
        service.appendCareerSources(interview, true);
        List<Map<String, Object>> sources = service.parseSources(interview);
        assertThat(sources).hasSize(1);
        assertThat(sources.get(0)).containsEntry("type", QuestionSources.TYPE_JD_DRIVEN);
        assertThat(String.valueOf(sources.get(0).get("detail")))
                .isEqualTo("已按职位 JD 要求点增强 AI 参考回答");
    }

    @Test
    void 已有BANK来源时追加而非覆盖() {
        Interview interview = Interview.start("i-1", "u-1", "模拟面试", "s-1", "app-1", "round-1");
        service.recordQuestionSources(interview, "Java 基础", 3);
        service.appendCareerSources(interview, true);
        List<Map<String, Object>> sources = service.parseSources(interview);
        assertThat(sources).hasSize(2);
        assertThat(sources.get(0)).containsEntry("type", QuestionSources.TYPE_BANK);
        assertThat(sources.get(1)).containsEntry("type", QuestionSources.TYPE_JD_DRIVEN);
    }

    @Test
    void 重复追加按type去重() {
        Interview interview = Interview.start("i-1", "u-1", "模拟面试", "s-1", "app-1", "round-1");
        service.appendCareerSources(interview, true);
        service.appendCareerSources(interview, true);
        assertThat(service.parseSources(interview)).hasSize(1);
    }

    @Test
    void 未关联申请或标记为假时不写() {
        Interview interview = Interview.start("i-1", "u-1", "模拟面试", "s-1");
        service.appendCareerSources(interview, true);
        assertThat(interview.getMetadata()).isNull();
        Interview linked = Interview.start("i-2", "u-1", "模拟面试", "s-1", "app-1", null);
        service.appendCareerSources(linked, false);
        assertThat(linked.getMetadata()).isNull();
    }
}
