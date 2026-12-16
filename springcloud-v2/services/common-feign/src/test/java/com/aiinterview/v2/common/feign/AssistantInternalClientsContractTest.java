package com.aiinterview.v2.common.feign;

import com.aiinterview.v2.common.feign.client.CareerInternalClient;
import com.aiinterview.v2.common.feign.client.InterviewInternalClient;
import com.aiinterview.v2.common.feign.client.QuestionInternalClient;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.openfeign.FeignClient;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 全局智能体新增内部契约锁定：不改计划①既有方法，仅追加。 */
class AssistantInternalClientsContractTest {

    @Test
    void questionClient契约锁定() {
        FeignClient annotation = QuestionInternalClient.class.getAnnotation(FeignClient.class);
        assertThat(annotation.name()).isEqualTo("question-service");
        assertThat(annotation.path()).isEqualTo("/internal/questions");
        List<String> names = Arrays.stream(QuestionInternalClient.class.getMethods())
                .map(java.lang.reflect.Method::getName)
                .filter(name -> !name.equals("toString") && !name.equals("hashCode") && !name.equals("equals"))
                .toList();
        assertThat(names).containsExactlyInAnyOrder("recommend", "aiGenerate");
    }

    @Test
    void interviewClient契约锁定() {
        FeignClient annotation = InterviewInternalClient.class.getAnnotation(FeignClient.class);
        assertThat(annotation.name()).isEqualTo("interview-service");
        assertThat(annotation.path()).isEqualTo("/internal/interviews");
        List<String> names = Arrays.stream(InterviewInternalClient.class.getMethods())
                .map(java.lang.reflect.Method::getName)
                .filter(name -> !name.equals("toString") && !name.equals("hashCode") && !name.equals("equals"))
                .toList();
        assertThat(names).containsExactly("mockCreate");
    }

    @Test
    void careerClient保留计划一既有方法并追加applicationSummaries() {
        List<String> names = Arrays.stream(CareerInternalClient.class.getMethods())
                .map(java.lang.reflect.Method::getName)
                .filter(name -> !name.equals("toString") && !name.equals("hashCode") && !name.equals("equals"))
                .toList();
        assertThat(names).contains("position", "resumeProfile", "applicationStatus", "stats", "applicationSummaries");
    }
}
