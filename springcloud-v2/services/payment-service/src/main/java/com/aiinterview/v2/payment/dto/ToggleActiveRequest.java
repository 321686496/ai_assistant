package com.aiinterview.v2.payment.dto;

import com.fasterxml.jackson.annotation.JsonAlias;

/**
 * 上下架快捷键入参。
 */
public record ToggleActiveRequest(@JsonAlias({"is_active", "active"}) Boolean active) {
}
