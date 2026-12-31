package com.aiinterview.v2.question.service;

import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.feign.client.AiQuestionsClient;
import com.aiinterview.v2.question.dto.AnswerSubmitCommand;
import com.aiinterview.v2.question.entity.GradingMode;
import com.aiinterview.v2.question.entity.PracticeRecord;
import com.aiinterview.v2.question.entity.PracticeSession;
import com.aiinterview.v2.question.entity.PracticeSource;
import com.aiinterview.v2.question.repository.PracticeRecordRepository;
import com.aiinterview.v2.question.repository.PracticeSessionRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.when;

@SpringBootTest(classes = PracticeGradingPersistenceTest.TestApp.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "spring.datasource.url=jdbc:h2:mem:practice-grading;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;INIT=CREATE SCHEMA IF NOT EXISTS questions;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.jpa.properties.hibernate.default_schema=questions", "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.flyway.enabled=false",
        "spring.cloud.discovery.enabled=false", "spring.cloud.nacos.discovery.enabled=false"
})
class PracticeGradingPersistenceTest {
    private static final String QUESTION = "{\"title\":\"Example\",\"content\":\"Explain it\",\"referenceAnswer\":\"Reference\"}";

    @Configuration
    @EnableAutoConfiguration
    @EntityScan(basePackageClasses = PracticeRecord.class)
    @EnableJpaRepositories(basePackageClasses = PracticeRecordRepository.class)
    @Import({PracticeSessionService.class, PracticeGradingWorker.class})
    static class TestApp { }

    @Autowired PracticeSessionRepository sessions;
    @Autowired PracticeRecordRepository records;
    @Autowired PracticeSessionService service;
    @Autowired PracticeGradingWorker worker;
    @Autowired ObjectMapper mapper;
    @MockitoBean RecommendService recommend;
    @MockitoBean QuestionAiGateway gateway;
    @MockitoBean AiQuestionsClient ai;

    @Test
    void finishesDeferredSessionAndPersistsFeedbackWithoutResubmittingAnswer() throws Exception {
        sessions.save(PracticeSession.create("deferred", "owner", PracticeSource.AI_GENERATED, null, List.of(), GradingMode.AFTER_FINISH));
        records.save(PracticeRecord.forGeneratedQuestion("deferred-1", "deferred", QUESTION));
        records.save(PracticeRecord.forGeneratedQuestion("deferred-2", "deferred", QUESTION));
        assertThat(service.answer("owner", "deferred", new AnswerSubmitCommand("deferred-1", "My answer", null))
                .record().gradingStatus()).isEqualTo("DEFERRED");
        assertThat(records.findClaimableGrading(Instant.now(), PageRequest.of(0, 10))).doesNotContain("deferred-1");
        service.finish("owner", "deferred");
        assertThat(records.findClaimableGrading(Instant.now(), PageRequest.of(0, 10)))
                .contains("deferred-1").doesNotContain("deferred-2");

        when(ai.feedback(any())).thenReturn(ApiResponse.ok(mapper.readTree("{\"feedback\":{\"score\":82}}")));
        when(gateway.call(eq("owner"), isNull(), eq("feedback"), eq("deferred-1"), any(), any()))
                .thenAnswer(invocation -> new QuestionAiGateway.AiCallResult(true,
                        invocation.<Supplier<JsonNode>>getArgument(5).get(), null));
        worker.grade("deferred-1");
        var history = service.detail("owner", "deferred").records().stream()
                .filter(record -> record.id().equals("deferred-1")).findFirst().orElseThrow();
        assertThat(history.userAnswer()).isEqualTo("My answer");
        assertThat(history.referenceAnswer()).isEqualTo("Reference");
        assertThat(history.gradingStatus()).isEqualTo("GRADED");
        assertThat(history.aiFeedback().path("score").asInt()).isEqualTo(82);
    }

    @Test
    void expiredLeaseCanBeReclaimedAndFailureCanBeRetried() {
        sessions.save(PracticeSession.create("immediate", "owner", PracticeSource.AI_GENERATED, null, List.of()));
        records.save(PracticeRecord.forGeneratedQuestion("immediate-1", "immediate", QUESTION));
        service.answer("owner", "immediate", new AnswerSubmitCommand("immediate-1", "Saved independently", null));
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        Instant staleLease = now.minusSeconds(1);
        assertThat(records.claimGrading("immediate-1", now.minusSeconds(2), staleLease)).isEqualTo(1);
        assertThat(records.claimGrading("immediate-1", now.minusSeconds(2), now.plusSeconds(10))).isZero();
        when(gateway.call(eq("owner"), isNull(), eq("feedback"), eq("immediate-1"), any(), any()))
                .thenReturn(new QuestionAiGateway.AiCallResult(false, null, "unavailable"));
        worker.grade("immediate-1");
        assertThat(records.completeGrading("immediate-1", staleLease, "GRADED", "{}" )).isZero();
        assertThat(service.detail("owner", "immediate").records().getFirst().gradingStatus()).isEqualTo("FAILED");
        var retry = service.retryGrading("owner", "immediate", "immediate-1");
        assertThat(retry.gradingStatus()).isEqualTo("QUEUED");
        assertThat(retry.userAnswer()).isEqualTo("Saved independently");
    }
}
