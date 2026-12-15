package com.aiinterview.v2.question.dto;

import java.util.List;

/**
 * 复盘统计视图。categoryAccuracy 仅题库题；weakTags 为错题标签频次 top5（规则式聚合）；
 * wrongRecords 携带完整题面（已作答故 referenceAnswer 已下发），前端可直接拿题面重练。
 */
public record ReviewView(List<PracticeRecordView> wrongRecords, List<CategoryAccuracy> categoryAccuracy,
                         List<SourceBreakdown> sourceBreakdown, List<WeakTag> weakTags) {

    /** 正确率口径：total=已自评 record 数，mastered=MASTERED 数，accuracy 两位小数。 */
    public record CategoryAccuracy(String category, long total, long mastered, double accuracy) {
    }

    /** 按 record 所属会话来源聚合的已自评分布。 */
    public record SourceBreakdown(String source, long total, long mastered, long fuzzy, long failed) {
    }

    public record WeakTag(String tag, long count) {
    }
}
