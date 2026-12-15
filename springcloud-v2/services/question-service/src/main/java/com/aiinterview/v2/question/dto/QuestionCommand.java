package com.aiinterview.v2.question.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 题目创建/更新命令。type/difficulty/status 传枚举名字符串，非法值由 Service 转 400；
 * 更新（PATCH）时全字段可选，null 表示不修改。
 */
public record QuestionCommand(
        @NotBlank(message = "标题不能为空") @Size(max = 200, message = "标题不能超过 200 字") String title,
        @Size(max = 20000, message = "题目内容过长") String content,
        String type,
        String category,
        String difficulty,
        List<String> tags,
        String referenceAnswer,
        String status) {
}
