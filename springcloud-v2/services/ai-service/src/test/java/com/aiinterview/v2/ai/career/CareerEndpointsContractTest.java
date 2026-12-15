package com.aiinterview.v2.ai.career;

import com.aiinterview.v2.common.feign.client.AiCareerClient;
import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 锁定计划②对计划① AiCareerClient 契约的服务端实现：
 * 路径前缀、5 个端点子路径与命令参数类型一旦变化，此测试立即失败。
 */
class CareerEndpointsContractTest {

    @Test
    void 端点前缀与计划一合同一致() {
        RequestMapping mapping = InternalCareerController.class.getAnnotation(RequestMapping.class);
        assertThat(mapping).isNotNull();
        assertThat(mapping.value()).containsExactly("/internal/ai/career");
    }

    @Test
    void 五个端点子路径与计划一逐字一致() {
        assertThat(postPaths("parseResume")).containsExactly("/resume-parse");
        assertThat(postPaths("analyzeJd")).containsExactly("/jd-analysis");
        assertThat(postPaths("roundBriefing")).containsExactly("/round-briefing");
        assertThat(postPaths("compareOffers")).containsExactly("/offer-compare");
        assertThat(postPaths("onboardingPlan")).containsExactly("/onboarding-plan");
    }

    @Test
    void 命令DTO复用AiCareerClient的记录类() throws Exception {
        Method parse = InternalCareerController.class.getMethod("parseResume", AiCareerClient.ResumeParseCommand.class);
        assertThat(parse.getReturnType()).isEqualTo(com.aiinterview.v2.common.api.ApiResponse.class);
        assertThat(InternalCareerController.class.getMethod("analyzeJd", AiCareerClient.JdAnalysisCommand.class)).isNotNull();
        assertThat(InternalCareerController.class.getMethod("roundBriefing", AiCareerClient.BriefingCommand.class)).isNotNull();
        assertThat(InternalCareerController.class.getMethod("compareOffers", AiCareerClient.OfferCompareCommand.class)).isNotNull();
        assertThat(InternalCareerController.class.getMethod("onboardingPlan", AiCareerClient.OnboardingPlanCommand.class)).isNotNull();
    }

    private List<String> postPaths(String methodName) {
        return Arrays.stream(InternalCareerController.class.getDeclaredMethods())
                .filter(m -> m.getName().equals(methodName))
                .filter(m -> m.isAnnotationPresent(PostMapping.class))
                .map(m -> m.getAnnotation(PostMapping.class).value()[0])
                .toList();
    }
}
