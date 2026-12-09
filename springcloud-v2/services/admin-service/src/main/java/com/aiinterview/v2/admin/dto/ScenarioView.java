package com.aiinterview.v2.admin.dto;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * 后台场景视图，复制自 interview-service，保留 questions 完整 JSON 结构。
 */
public record ScenarioView(String id, String title, String description, String category, String difficulty,
                           int durationMin, List<Map<String, Object>> questions, boolean active, int sort,
                           Instant createdAt) {
}
