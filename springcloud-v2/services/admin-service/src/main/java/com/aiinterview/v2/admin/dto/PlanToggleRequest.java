package com.aiinterview.v2.admin.dto;

import com.fasterxml.jackson.annotation.JsonAlias;

/**
 * 套餐上下架入参，兼容 is_active。
 */
public record PlanToggleRequest(@JsonAlias({"is_active", "active"}) Boolean active) {
}
