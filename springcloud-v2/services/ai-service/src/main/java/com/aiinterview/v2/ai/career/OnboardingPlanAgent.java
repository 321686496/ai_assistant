package com.aiinterview.v2.ai.career;

import com.aiinterview.v2.common.feign.client.AiCareerClient;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Service;

/**
 * 入职计划 Agent：Offer 数据 + 入职职位 JD 分析 → data：{"checklist":[...],"goals":{...}}。
 * 顶层键 checklist/goals 是 career 侧 OnboardingPlanService.payloadField 的硬合同
 * （拆分落库为 OnboardingPlan.checklistJson 与 goalsJson），schema 见 Produces 第 2.5 节。
 */
@Service
public class OnboardingPlanAgent {

    static final String SKILL = "onboarding-plan";
    static final int MAX_TOKENS = 2400;

    private final CareerAgentSupport support;

    public OnboardingPlanAgent(CareerAgentSupport support) {
        this.support = support;
    }

    public JsonNode onboardingPlan(AiCareerClient.OnboardingPlanCommand command) {
        String userBlock = """
                请为已接受的 Offer 生成入职计划，输出 data（顶层键固定为 checklist 与 goals）。

                Offer 数据：
                %s

                入职职位 JD 分析（为「%s」时按通用岗位保守制定）：
                %s""".formatted(
                support.compact(command.offer()),
                CareerAgentSupport.NO_INPUT,
                support.compact(command.positionAnalysis()));
        return support.run(SKILL, userBlock, MAX_TOKENS);
    }
}
