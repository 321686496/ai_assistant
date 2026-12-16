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

/** 题目来源 metadata：记录条件、幂等、文案与解析；未关联申请时行为与旧版一致。 */
class InterviewSourcesTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final InterviewService service = new InterviewService(
            Mockito.mock(InterviewRepository.class), Mockito.mock(UtteranceRepository.class),
            Mockito.mock(AnswerRepository.class), Mockito.mock(QuotaGateway.class),
            Mockito.mock(ReportGateway.class), mapper, "./data/audio");

    @Test
    void 关联申请且推送题目时记录BANK来源() {
        Interview interview = Interview.start("i-1", "u-1", "模拟面试", "s-1", "app-1", "round-1");
        service.recordQuestionSources(interview, "Java 基础", 3);
        assertThat(interview.getMetadata()).isNotBlank();
        List<Map<String, Object>> sources = service.parseSources(interview);
        assertThat(sources).hasSize(1);
        assertThat(sources.get(0)).containsEntry("type", QuestionSources.TYPE_BANK).containsEntry("count", 3);
        assertThat(String.valueOf(sources.get(0).get("detail"))).isEqualTo("场景「Java 基础」推送 3 题");
    }

    @Test
    void 未关联申请时不记录保持旧行为() {
        Interview interview = Interview.start("i-1", "u-1", "模拟面试", "s-1");
        service.recordQuestionSources(interview, "Java 基础", 3);
        assertThat(interview.getMetadata()).isNull();
        assertThat(service.parseSources(interview)).isEmpty();
    }

    @Test
    void 无推送题目时不记录() {
        Interview interview = Interview.start("i-1", "u-1", "模拟面试", "s-1", "app-1", null);
        service.recordQuestionSources(interview, "Java 基础", 0);
        assertThat(interview.getMetadata()).isNull();
    }

    @Test
    void 已有来源时幂等不覆盖() {
        Interview interview = Interview.start("i-1", "u-1", "模拟面试", "s-1", "app-1", null);
        service.recordQuestionSources(interview, "Java 基础", 3);
        service.recordQuestionSources(interview, "另一个场景", 5);
        assertThat(String.valueOf(service.parseSources(interview).get(0).get("detail")))
                .isEqualTo("场景「Java 基础」推送 3 题");
    }

    @Test
    void metadata缺失或非法时解析为空() {
        Interview interview = Interview.start("i-1", "u-1", "模拟面试", "s-1");
        assertThat(service.parseSources(interview)).isEmpty();
        interview.recordSources("not-json");
        assertThat(service.parseSources(interview)).isEmpty();
        interview.recordSources("{\"sources\":\"不是数组\"}");
        assertThat(service.parseSources(interview)).isEmpty();
    }

    @Test
    void recordSources空白入参不写入() {
        Interview interview = Interview.start("i-1", "u-1", "模拟面试", "s-1");
        interview.recordSources("   ");
        assertThat(interview.getMetadata()).isNull();
    }

    @Test
    void 场景标题缺失时文案兜底() {
        Map<String, Object> source = QuestionSources.bank("  ", 2);
        assertThat(String.valueOf(source.get("detail"))).isEqualTo("场景「未命名场景」推送 2 题");
        assertThat(source.get("type")).isEqualTo(QuestionSources.TYPE_BANK);
    }
}
