package com.aiinterview.v2.interview.dto;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * 后台场景视图：包含评分要点等完整字段。
 */
public record ScenarioAdminView(String id, String title, String description, String category, String difficulty,
                                int durationMin, List<Map<String, Object>> questions, boolean active, int sort,
                                Instant createdAt) {
}
