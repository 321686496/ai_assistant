package com.aiinterview.v2.ai.career;

import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.feign.client.AiCareerClient;
import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.function.Supplier;

/**
 * career-service 专用内部 AI 端点（计划① AiCareerClient 契约的服务端实现，
 * /internal/** 由 InternalAuthFilter 的 X-Internal-Token 保护）。
 * 成功：HTTP 200 + ApiResponse.ok(data=Agent 产出 JSON 对象，不带 generated 包装)；
 * 失败：CareerAgentException（固定 422）经 GlobalExceptionHandler 渲染为
 * ApiResponse.failure（data=null，error.code/message）——HTTP 恒不为 5xx，
 * career 侧 CareerAiGateway 捕获 FeignException 后统一走 generated=false + 配额退款。
 */
@RestController
@RequestMapping("/internal/ai/career")
public class InternalCareerController {

    private static final Logger log = LoggerFactory.getLogger(InternalCareerController.class);

    // Task 8 最终形态：注入 5 个 Agent（ResumeParse + JdAnalysis + RoundBriefing + OfferCompare + OnboardingPlan）
    private final ResumeParseAgent resumeParseAgent;
    private final JdAnalysisAgent jdAnalysisAgent;
    private final RoundBriefingAgent roundBriefingAgent;
    private final OfferCompareAgent offerCompareAgent;
    private final OnboardingPlanAgent onboardingPlanAgent;

    public InternalCareerController(ResumeParseAgent resumeParseAgent, JdAnalysisAgent jdAnalysisAgent,
                                    RoundBriefingAgent roundBriefingAgent, OfferCompareAgent offerCompareAgent,
                                    OnboardingPlanAgent onboardingPlanAgent) {
        this.resumeParseAgent = resumeParseAgent;
        this.jdAnalysisAgent = jdAnalysisAgent;
        this.roundBriefingAgent = roundBriefingAgent;
        this.offerCompareAgent = offerCompareAgent;
        this.onboardingPlanAgent = onboardingPlanAgent;
    }

    /** 简历解析 → profileJson（Produces §2.1）。 */
    @PostMapping("/resume-parse")
    public ApiResponse<JsonNode> parseResume(@RequestBody AiCareerClient.ResumeParseCommand command) {
        return respond("resume-parse", () -> resumeParseAgent.parse(command));
    }

    /** JD 分析 → analysisJson（Produces §2.2）。 */
    @PostMapping("/jd-analysis")
    public ApiResponse<JsonNode> analyzeJd(@RequestBody AiCareerClient.JdAnalysisCommand command) {
        return respond("jd-analysis", () -> jdAnalysisAgent.analyze(command));
    }

    /** 轮次前情提纲 → briefingJson（Produces §2.3）。 */
    @PostMapping("/round-briefing")
    public ApiResponse<JsonNode> roundBriefing(@RequestBody AiCareerClient.BriefingCommand command) {
        return respond("round-briefing", () -> roundBriefingAgent.roundBriefing(command));
    }

    /** 多 Offer 对比 → analysisJson（Produces §2.4）。 */
    @PostMapping("/offer-compare")
    public ApiResponse<JsonNode> compareOffers(@RequestBody AiCareerClient.OfferCompareCommand command) {
        return respond("offer-compare", () -> offerCompareAgent.compareOffers(command));
    }

    /** 入职计划 → data：{"checklist":[...],"goals":{...}}（Produces §2.5）。 */
    @PostMapping("/onboarding-plan")
    public ApiResponse<JsonNode> onboardingPlan(@RequestBody AiCareerClient.OnboardingPlanCommand command) {
        return respond("onboarding-plan", () -> onboardingPlanAgent.onboardingPlan(command));
    }

    /** 统一降级包装：未预期异常一律转 422 降级信封，内部端点永不 5xx。 */
    private ApiResponse<JsonNode> respond(String action, Supplier<JsonNode> call) {
        try {
            return ApiResponse.ok(call.get());
        } catch (CareerAgentException e) {
            log.warn("career Agent 降级 action={} code={}: {}", action, e.getCode(), e.getMessage());
            throw e;
        } catch (Exception e) {
            log.error("career Agent 未预期异常 action={}", action, e);
            throw new CareerAgentException("AI_GENERATION_FAILED", "AI 生成失败，请稍后重试");
        }
    }
}
