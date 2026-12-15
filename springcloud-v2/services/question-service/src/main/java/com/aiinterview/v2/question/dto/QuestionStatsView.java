package com.aiinterview.v2.question.dto;

import java.util.Map;

/** 题库统计（管理端题库页顶部）；byType/byCategory 为全量题目按类型/岗位方向聚合。 */
public record QuestionStatsView(long total, long draft, long published, long disabled,
                                Map<String, Long> byType, Map<String, Long> byCategory) {
}
