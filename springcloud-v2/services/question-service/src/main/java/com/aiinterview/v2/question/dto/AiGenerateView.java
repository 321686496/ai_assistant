package com.aiinterview.v2.question.dto;

import java.util.List;

/**
 * AI 生题结果。generated=false 时 sessionId 为 null、records 为空、error 带说明（配额已退款，可重试）；
 * records 为按题组预创建的作答记录（题面来自 AI，referenceAnswer 未作答为 null）。
 */
public record AiGenerateView(boolean generated, String sessionId, List<PracticeRecordView> records, String error) {
}
