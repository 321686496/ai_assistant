package com.aiinterview.v2.career.entity;

/** 轮次状态机：仅 PLANNED→COMPLETED、PLANNED→CANCELLED。 */
public enum RoundStatus {

    PLANNED, COMPLETED, CANCELLED;

    public boolean canTransitionTo(RoundStatus target) {
        if (target == null || target == this || this != PLANNED) {
            return false;
        }
        return target == COMPLETED || target == CANCELLED;
    }
}
