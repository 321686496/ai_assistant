package com.aiinterview.v2.ai.career;

import com.aiinterview.v2.common.feign.client.AiCareerClient;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Service;

/**
 * 轮次前情提纲 Agent：JD 分析 + 简历档案 + 前几轮复盘摘要 + 公司信息 → briefingJson
 * （公司速览/高频问题预测/自我介绍要点/弱化点/反问建议）。
 * 输出 schema 见本计划 Produces 第 2.3 节；career 侧把 data 整体落库为 InterviewRound.briefingJson。
 * 注意：career 第一版对 previousSummaries 传 List.of()，Agent 必须容忍空列表。
 */
@Service
public class RoundBriefingAgent {

    static final String SKILL = "round-briefing";
    static final int MAX_TOKENS = 2200;

    private final CareerAgentSupport support;

    public RoundBriefingAgent(CareerAgentSupport support) {
        this.support = support;
    }

    public JsonNode roundBriefing(AiCareerClient.BriefingCommand command) {
        String userBlock = """
                请为即将到来的面试轮次生成前情提纲，输出 briefingJson。

                职位 JD 分析：
                %s

                简历档案：
                %s

                前几轮复盘摘要（数组）：
                %s

                公司信息：
                %s""".formatted(
                support.compact(command.positionAnalysis()),
                support.compact(command.resumeProfile()),
                support.compactList(command.previousSummaries()),
                support.compact(command.companyInfo()));
        return support.run(SKILL, userBlock, MAX_TOKENS);
    }
}
