package com.aiinterview.v2.common.feign.client;

import com.aiinterview.v2.common.quota.QuotaKeys;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.openfeign.FeignClient;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 锁定内部客户端契约：服务名、路径前缀与方法名一旦变化，此测试立即失败，
 * 防止计划②③④⑤⑥依赖的跨服务合同被无意破坏。
 */
class InternalClientsContractTest {

    @Test
    void knowledgeExtractClient契约() {
        FeignClient annotation = KnowledgeExtractClient.class.getAnnotation(FeignClient.class);
        assertThat(annotation.name()).isEqualTo("knowledge-service");
        assertThat(annotation.path()).isEqualTo("/internal/knowledge");
        assertThat(methodNames(KnowledgeExtractClient.class)).containsExactly("extract");
    }

    @Test
    void userAiQuotaClient契约() {
        FeignClient annotation = UserAiQuotaClient.class.getAnnotation(FeignClient.class);
        assertThat(annotation.name()).isEqualTo("user-service");
        assertThat(annotation.path()).isEqualTo("/internal/users");
        assertThat(methodNames(UserAiQuotaClient.class))
                .containsExactlyInAnyOrder("aiDebit", "refundQuietly", "aiUsageStats");
    }

    @Test
    void careerInternalClient契约() {
        FeignClient annotation = CareerInternalClient.class.getAnnotation(FeignClient.class);
        assertThat(annotation.name()).isEqualTo("career-service");
        assertThat(annotation.path()).isEqualTo("/internal/career");
        // 计划④追加 applicationSummaries；Coach/generate_briefing 追加
        // applicationResumeProfile、company、attachBriefing；既有方法签名不得变动
        assertThat(methodNames(CareerInternalClient.class))
                .containsExactlyInAnyOrder("position", "resumeProfile", "applicationStatus", "stats",
                        "applicationSummaries", "applicationResumeProfile", "company", "attachBriefing");
    }

    @Test
    void aiCareerClient契约() {
        FeignClient annotation = AiCareerClient.class.getAnnotation(FeignClient.class);
        assertThat(annotation.name()).isEqualTo("ai-service");
        assertThat(annotation.path()).isEqualTo("/internal/ai/career");
        assertThat(methodNames(AiCareerClient.class))
                .containsExactlyInAnyOrder("parseResume", "analyzeJd", "roundBriefing", "compareOffers", "onboardingPlan");
    }

    @Test
    void aiQuestionsClient契约() {
        FeignClient annotation = AiQuestionsClient.class.getAnnotation(FeignClient.class);
        assertThat(annotation.name()).isEqualTo("ai-service");
        assertThat(annotation.path()).isEqualTo("/internal/ai/questions");
        assertThat(methodNames(AiQuestionsClient.class))
                .containsExactlyInAnyOrder("generateQuestionSet", "feedback");
    }

    @Test
    void 配额key常量可被客户端注释引用() {
        assertThat(QuotaKeys.ALL).isNotEmpty();
    }

    private List<String> methodNames(Class<?> type) {
        return Arrays.stream(type.getDeclaredMethods()).map(Method::getName).toList();
    }
}
