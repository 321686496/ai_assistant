package com.aiinterview.v2.question.dto;

import java.util.List;

/** 管理侧分页结果（Task 12 admin-service 原样透传、计划⑤题库管理页渲染）。 */
public record QuestionPageView(List<QuestionView> items, long total, int page, int size) {
}
