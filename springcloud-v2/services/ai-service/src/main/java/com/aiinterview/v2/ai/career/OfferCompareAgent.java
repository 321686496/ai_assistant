package com.aiinterview.v2.ai.career;

import com.aiinterview.v2.common.feign.client.AiCareerClient;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Service;

/**
 * 多 Offer 对比 Agent：2~N 个 Offer 结构化数据 + 用户偏好 → analysisJson
 * （量化对比/维度评分/风险提示/建议倾向）。输出 schema 见本计划 Produces 第 2.4 节；
 * career 侧即时返回不落库。金额字段为用户自由填写的字符串，数值规整由提示词约束。
 */
@Service
public class OfferCompareAgent {

    static final String SKILL = "offer-compare";
    static final int MAX_TOKENS = 2200;

    private final CareerAgentSupport support;

    public OfferCompareAgent(CareerAgentSupport support) {
        this.support = support;
    }

    public JsonNode compareOffers(AiCareerClient.OfferCompareCommand command) {
        String userBlock = """
                请对比以下 Offer 并输出 analysisJson。

                Offer 列表（每个对象的 id 需原样回填到输出的 offerId）：
                %s

                用户偏好（为「%s」时按通用平衡权重）：
                %s""".formatted(
                support.compactList(command.offers()),
                CareerAgentSupport.NO_INPUT,
                support.compact(command.preference()));
        return support.run(SKILL, userBlock, MAX_TOKENS);
    }
}
