package com.aiinterview.v2.common.feign.client;

import com.aiinterview.v2.common.api.ApiResponse;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

import java.util.List;

/**
 * ai-service career 组 Agent 的内部契约（计划②实现 /internal/ai/career/* 五个端点）。
 * data 为各 Agent 产出的 JSON 对象（落库前由调用方序列化为字符串）；AI 不可用或降级时
 * data 返回 null 并由 error.code/message 说明（career 侧据此保持字段为空、不阻塞状态机）。
 */
@FeignClient(name = "ai-service", path = "/internal/ai/career")
public interface AiCareerClient {

    /** 简历解析：输出 profileJson（教育/经历/项目/技能/亮点/风险点）。 */
    @PostMapping("/resume-parse")
    ApiResponse<JsonNode> parseResume(@RequestBody ResumeParseCommand command);

    /** JD 分析：输出 analysisJson（职责/要求/技术栈/考察点/薪资线索 + 匹配度、差距清单）。 */
    @PostMapping("/jd-analysis")
    ApiResponse<JsonNode> analyzeJd(@RequestBody JdAnalysisCommand command);

    /** 轮次前情提要：输出 briefingJson（公司速览/高频问题预测/自我介绍要点/弱化点/反问建议）。 */
    @PostMapping("/round-briefing")
    ApiResponse<JsonNode> roundBriefing(@RequestBody BriefingCommand command);

    /** 多 Offer 对比：输出量化对比/维度评分/风险提示/建议倾向。 */
    @PostMapping("/offer-compare")
    ApiResponse<JsonNode> compareOffers(@RequestBody OfferCompareCommand command);

    /** 入职计划：输出 checklistJson（入职清单）+ goalsJson（30/60/90 天草案）。 */
    @PostMapping("/onboarding-plan")
    ApiResponse<JsonNode> onboardingPlan(@RequestBody OnboardingPlanCommand command);

    record ResumeParseCommand(String userId, String resumeId, String rawText) {
    }

    /** resumeProfile 为调用方传入的简历档案 JSON，可空（无简历时只解析 JD）。 */
    record JdAnalysisCommand(String userId, String positionId, String jdText, JsonNode resumeProfile) {
    }

    /** previousSummaries 为前几轮复盘摘要数组（可空）；companyInfo 为公司信息对象（可空）。 */
    record BriefingCommand(String userId, String roundId, JsonNode positionAnalysis,
                           JsonNode resumeProfile, List<JsonNode> previousSummaries, JsonNode companyInfo) {
    }

    /** preference 为用户偏好对象（可空，首版为简单表单输入）。 */
    record OfferCompareCommand(String userId, List<JsonNode> offers, JsonNode preference) {
    }

    record OnboardingPlanCommand(String userId, String offerId, JsonNode offer, JsonNode positionAnalysis) {
    }
}
