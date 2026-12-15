package com.aiinterview.v2.career.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Task 12 占位实现：仅补齐 OfferService.accept 的依赖闭环（保持 Spring 装配可启动）。
 * Task 13 落地真实的入职计划生成/查询/人工编辑（扣 onboardingPlan 配额、幂等、AI 失败降级），
 * 届时整体替换本类，方法签名 `generate(String userId, String applicationId, String offerId)`
 * 与返回体键（generated/plan/error）保持不变。
 */
@Service
public class OnboardingPlanService {

    @Transactional
    public Map<String, Object> generate(String userId, String applicationId, String offerId) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("generated", false);
        body.put("plan", null);
        body.put("error", "入职计划生成将在 Task 13 开放");
        return body;
    }
}
