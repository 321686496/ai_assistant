package com.aiinterview.v2.admin.dto;

import java.util.List;

/**
 * 后台套餐视图（透传 payment-service）。
 */
public record AdminPlanView(String code, String name, String description, int priceCents, int durationDays,
                            int quotaMinutes, int reportCredits, int resumeParseCredits, List<String> features,
                            boolean active, int sort) {
}
