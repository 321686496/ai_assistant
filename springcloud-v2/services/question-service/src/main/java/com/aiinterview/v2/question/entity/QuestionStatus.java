package com.aiinterview.v2.question.entity;

/**
 * 题目状态：仅 PUBLISHED 会被推荐与刷题会话使用；管理侧可在三种状态间自由切换，无状态机限制。
 */
public enum QuestionStatus {
    DRAFT, PUBLISHED, DISABLED
}
