package com.aiinterview.v2.common.quota;

import java.util.Set;

/**
 * AI 动作配额项 key（跨服务合同）：career-service / question-service 等服务经 user-service
 * 幂等扣减时携带。每次 AI 动作固定扣 1 次 credit：
 * RESUME_PARSE 从独立的简历解析次数池（resume_parse_credits）扣除，
 * 其余 AI 动作从复盘/AI 次数池（report_credits）扣除。key 同时用于流水记录与后台统计。
 */
public final class QuotaKeys {

    /** 简历 AI 解析（上传触发 / 手动重试）。 */
    public static final String RESUME_PARSE = "resumeParse";
    /** 多 Offer 对比。 */
    public static final String OFFER_COMPARE = "offerCompare";
    /** Offer 接受后自动生成入职计划。 */
    public static final String ONBOARDING_PLAN = "onboardingPlan";
    /** AI 生题（question-service POST /questions/ai-generate）。 */
    public static final String AI_QUESTION_GEN = "aiQuestionGen";

    /** 全部合法 key；服务端据此校验未知 key（新增 key 只需在此追加一行）。 */
    public static final Set<String> ALL = Set.of(RESUME_PARSE, OFFER_COMPARE, ONBOARDING_PLAN, AI_QUESTION_GEN);

    private QuotaKeys() {
    }
}
