package com.aiinterview.v2.career.entity;

/** Offer 状态机：仅 RECEIVED→ACCEPTED/DECLINED/EXPIRED，terminal 不可再流转。 */
public enum OfferStatus {

    RECEIVED, ACCEPTED, DECLINED, EXPIRED;

    public boolean isTerminal() {
        return this != RECEIVED;
    }

    public boolean canTransitionTo(OfferStatus target) {
        if (target == null || target == this || isTerminal()) {
            return false;
        }
        return target == ACCEPTED || target == DECLINED || target == EXPIRED;
    }
}
