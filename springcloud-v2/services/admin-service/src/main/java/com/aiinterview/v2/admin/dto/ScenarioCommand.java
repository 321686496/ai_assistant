package com.aiinterview.v2.admin.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.Map;

/**
 * 场景创建/更新请求，字段与 interview-service 的 ScenarioCommand 保持一致。
 */
public record ScenarioCommand(
        @NotBlank @Size(max = 128) String title,
        @Size(max = 500) String description,
        @Size(max = 32) String category,
        @Size(max = 16) String difficulty,
        @Positive Integer durationMin,
        List<Map<String, Object>> questions,
        Boolean active,
        Integer sort) {
}
