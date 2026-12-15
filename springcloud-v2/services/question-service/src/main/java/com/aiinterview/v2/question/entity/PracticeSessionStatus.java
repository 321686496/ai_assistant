package com.aiinterview.v2.question.entity;

/** 刷题会话状态：ONGOING 可继续作答；FINISHED 后作答返回 409（finish 幂等）。 */
public enum PracticeSessionStatus {
    ONGOING, FINISHED
}
