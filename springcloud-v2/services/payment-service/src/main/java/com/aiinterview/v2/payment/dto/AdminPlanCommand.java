package com.aiinterview.v2.payment.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 后台保存套餐入参：兼容旧版 snake_case 字段。
 */
public record AdminPlanCommand(@Size(max = 32) String code,
                               @NotBlank @Size(max = 128) String name,
                               String description,
                               @JsonAlias("price_cents") Integer priceCents,
                               @JsonAlias("duration_days") Integer durationDays,
                               @JsonAlias("quota_minutes") Integer quotaMinutes,
                               @JsonAlias("report_credits") Integer reportCredits,
                               @JsonAlias("resume_parse_credits") Integer resumeParseCredits,
                               List<String> features,
                               Integer sort,
                               @JsonAlias({"is_active", "active"}) Boolean active) {
}
