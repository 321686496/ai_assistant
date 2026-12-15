package com.aiinterview.v2.career.entity;

/**
 * 申请状态机：主链 WISHLIST→APPLIED→INTERVIEWING→OFFER→ACCEPTED 允许向前跳级；
 * REJECTED/CLOSED 可从任意非 terminal 状态进入；三个 terminal 状态不可再流转。
 */
public enum ApplicationStatus {

    WISHLIST, APPLIED, INTERVIEWING, OFFER, ACCEPTED, REJECTED, CLOSED;

    /** 主链推进顺序，REJECTED/CLOSED 不参与排序。 */
    private static final int CHAIN_STEPS = 4; // WISHLIST..ACCEPTED 共 5 个状态，索引 0-4

    public boolean isTerminal() {
        return this == ACCEPTED || this == REJECTED || this == CLOSED;
    }

    public boolean canTransitionTo(ApplicationStatus target) {
        if (target == null || target == this || isTerminal()) {
            return false;
        }
        if (target == REJECTED || target == CLOSED) {
            return true;
        }
        if (target == WISHLIST) {
            return false;
        }
        return ordinal() < target.ordinal() && target.ordinal() <= CHAIN_STEPS;
    }
}
