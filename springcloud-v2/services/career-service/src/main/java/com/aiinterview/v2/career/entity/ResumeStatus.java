package com.aiinterview.v2.career.entity;

/**
 * 简历解析状态机（对齐 knowledge-service 文档状态机）：
 * PROCESSING → READY（文本+AI 档案完成；AI 失败也 READY，profile 为空可重试）
 * PROCESSING → FAILED（文本抽取失败；重新上传新版本恢复）。
 */
public enum ResumeStatus {

    PROCESSING, READY, FAILED;
}
