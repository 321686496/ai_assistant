package com.aiinterview.v2.question.dto;

/** 作答提交结果：AI 批改失败时 feedbackGenerated=false 且 error 带说明（作答本身已落库）。 */
public record AnswerResultView(PracticeRecordView record, boolean feedbackGenerated, String error) {
}
