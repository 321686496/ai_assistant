package com.aiinterview.v2.ai.career;

import com.aiinterview.v2.common.feign.client.AiCareerClient;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Service;

/**
 * JD 分析 Agent：JD 原文 + 可选简历档案 → analysisJson
 * （职责/要求/技术栈/考察点/薪资线索 + 匹配度评分、差距清单）。
 * 输出 schema 见本计划 Produces 第 2.2 节；该结构同时是
 * BriefingCommand.positionAnalysis 与 OnboardingPlanCommand.positionAnalysis 的输入形状。
 */
@Service
public class JdAnalysisAgent {

    static final String SKILL = "jd-analysis";
    static final int MAX_TOKENS = 1800;
    /** JD 原文进入提示词的最大字符数。 */
    static final int MAX_JD_TEXT_CHARS = 20_000;

    private final CareerAgentSupport support;

    public JdAnalysisAgent(CareerAgentSupport support) {
        this.support = support;
    }

    public JsonNode analyze(AiCareerClient.JdAnalysisCommand command) {
        if (command == null || command.jdText() == null || command.jdText().isBlank()) {
            throw new CareerAgentException("EMPTY_JD_TEXT", "JD 原文为空，无法分析");
        }
        String userBlock = """
                请分析以下 JD，输出 analysisJson。

                JD 原文：
                %s

                简历档案（为「%s」时 matchScore 输出 null、gaps 输出 []）：
                %s""".formatted(
                CareerAgentSupport.truncate(command.jdText(), MAX_JD_TEXT_CHARS),
                CareerAgentSupport.NO_INPUT,
                support.compact(command.resumeProfile()));
        return support.run(SKILL, userBlock, MAX_TOKENS);
    }
}
