package com.aiinterview.v2.ai.career;

import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.feign.client.AiCareerClient;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 内部端点降级语义：成功 ApiResponse.ok(data=产出)；CareerAgentException 原样透传
 * （由 common-web GlobalExceptionHandler 渲染 422 + failure 信封）；未预期异常兜底转
 * AI_GENERATION_FAILED——内部端点永不 5xx。
 */
class InternalCareerControllerTest {

    // Task 8 最终形态：mock 5 个 Agent，与 InternalCareerController 的 5 参构造器一一对应
    private ResumeParseAgent resumeParseAgent;
    private JdAnalysisAgent jdAnalysisAgent;
    private RoundBriefingAgent roundBriefingAgent;
    private OfferCompareAgent offerCompareAgent;
    private OnboardingPlanAgent onboardingPlanAgent;
    private InternalCareerController controller;
    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        resumeParseAgent = mock(ResumeParseAgent.class);
        jdAnalysisAgent = mock(JdAnalysisAgent.class);
        roundBriefingAgent = mock(RoundBriefingAgent.class);
        offerCompareAgent = mock(OfferCompareAgent.class);
        onboardingPlanAgent = mock(OnboardingPlanAgent.class);
        controller = new InternalCareerController(resumeParseAgent, jdAnalysisAgent, roundBriefingAgent,
                offerCompareAgent, onboardingPlanAgent);
    }

    @Test
    void 简历解析成功返回ok包裹的产出() {
        JsonNode payload = mapper.createObjectNode().put("summary", "5 年 Java");
        when(resumeParseAgent.parse(any())).thenReturn(payload);

        ApiResponse<JsonNode> response = controller.parseResume(
                new AiCareerClient.ResumeParseCommand("u-1", "r-1", "张三的简历"));

        assertThat(response.success()).isTrue();
        assertThat(response.data()).isSameAs(payload);
        assertThat(response.error()).isNull();
    }

    @Test
    void 降级异常原样透传由GlobalExceptionHandler渲染422() {
        when(resumeParseAgent.parse(any()))
                .thenThrow(new CareerAgentException("AI_NOT_CONFIGURED", "未配置模型密钥"));

        assertThatThrownBy(() -> controller.parseResume(
                new AiCareerClient.ResumeParseCommand("u-1", "r-1", "张三的简历")))
                .isInstanceOfSatisfying(CareerAgentException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(422);
                    assertThat(e.getCode()).isEqualTo("AI_NOT_CONFIGURED");
                });
    }

    @Test
    void 未预期异常统一转为AI_GENERATION_FAILED() {
        when(resumeParseAgent.parse(any())).thenThrow(new IllegalStateException("boom"));

        assertThatThrownBy(() -> controller.parseResume(
                new AiCareerClient.ResumeParseCommand("u-1", "r-1", "张三的简历")))
                .isInstanceOfSatisfying(CareerAgentException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(422);
                    assertThat(e.getCode()).isEqualTo("AI_GENERATION_FAILED");
                });
    }

    @Test
    void jd分析成功返回ok包裹的产出() {
        JsonNode payload = mapper.createObjectNode().put("matchScore", 78);
        when(jdAnalysisAgent.analyze(any())).thenReturn(payload);

        ApiResponse<JsonNode> response = controller.analyzeJd(
                new AiCareerClient.JdAnalysisCommand("u-1", "p-1", "负责订单系统研发", null));

        assertThat(response.success()).isTrue();
        assertThat(response.data()).isSameAs(payload);
    }

    @Test
    void 轮次提纲成功返回ok包裹的产出() {
        JsonNode payload = mapper.createObjectNode().putArray("predictedQuestions").addObject()
                .put("question", "讲讲 Kafka 消息丢失场景");
        when(roundBriefingAgent.roundBriefing(any())).thenReturn(payload);

        ApiResponse<JsonNode> response = controller.roundBriefing(
                new AiCareerClient.BriefingCommand("u-1", "rd-1", null, null, null, null));

        assertThat(response.success()).isTrue();
        assertThat(response.data()).isSameAs(payload);
    }

    @Test
    void offer对比成功返回ok包裹的产出() {
        JsonNode payload = mapper.createObjectNode().put("verdict", "倾向 Offer A");
        when(offerCompareAgent.compareOffers(any())).thenReturn(payload);

        ApiResponse<JsonNode> response = controller.compareOffers(new AiCareerClient.OfferCompareCommand(
                "u-1", List.of(mapper.createObjectNode().put("id", "of-1"),
                mapper.createObjectNode().put("id", "of-2")), null));

        assertThat(response.success()).isTrue();
        assertThat(response.data()).isSameAs(payload);
    }

    @Test
    void 入职计划成功返回ok包裹的产出() {
        JsonNode payload = mapper.createObjectNode().putArray("checklist").addObject()
                .put("item", "与 HR 确认报到时间");
        when(onboardingPlanAgent.onboardingPlan(any())).thenReturn(payload);

        ApiResponse<JsonNode> response = controller.onboardingPlan(new AiCareerClient.OnboardingPlanCommand(
                "u-1", "of-1", mapper.createObjectNode().put("id", "of-1"), null));

        assertThat(response.success()).isTrue();
        assertThat(response.data()).isSameAs(payload);
    }
}
