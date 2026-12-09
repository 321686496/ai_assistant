package com.aiinterview.v2.interview.dto;

import java.util.List;

/**
 * 对外场景视图：只下发题干，隐藏评分要点。
 */
public record ScenarioView(String id, String title, String description, String category, String difficulty,
                           int durationMin, int questionCount, List<String> questions) {
}
