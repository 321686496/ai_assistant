package com.aiinterview.v2.career.web;

import com.aiinterview.v2.career.dto.OnboardingPlanDtos.OnboardingPlanUpdateCommand;
import com.aiinterview.v2.career.dto.OnboardingPlanDtos.OnboardingPlanView;
import com.aiinterview.v2.career.service.OnboardingPlanService;
import com.aiinterview.v2.common.api.ApiPaths;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.security.UserContext;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 入职计划端点：以 applicationId 定位（与申请一对一）。
 */
@RestController
@RequestMapping(ApiPaths.CAREER + "/onboarding-plans")
public class OnboardingPlanController {

    private final OnboardingPlanService planService;

    public OnboardingPlanController(OnboardingPlanService planService) {
        this.planService = planService;
    }

    /** 无计划时 data 为 null（前端展示"接受 Offer 后自动生成"）。 */
    @GetMapping("/{applicationId}")
    public ApiResponse<OnboardingPlanView> get(@PathVariable String applicationId) {
        return ApiResponse.ok(planService.get(UserContext.requireUserId(), applicationId));
    }

    /** 人工编辑覆盖（只改传入字段，不刷新 generatedAt）。 */
    @PatchMapping("/{applicationId}")
    public ApiResponse<OnboardingPlanView> update(@PathVariable String applicationId,
                                                  @RequestBody OnboardingPlanUpdateCommand command) {
        return ApiResponse.ok(planService.update(UserContext.requireUserId(), applicationId, command));
    }
}
