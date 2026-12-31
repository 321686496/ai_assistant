package com.aiinterview.v2.question.dto;

import jakarta.validation.constraints.NotBlank;

/** 作答提交命令：recordId 定位预创建记录；requestId 保留兼容旧客户端；相同答案重试按 recordId 去重。 */
public record AnswerSubmitCommand(
        @NotBlank(message = "recordId 不能为空") String recordId,
        @NotBlank(message = "作答内容不能为空") String userAnswer,
        String requestId) {
}
