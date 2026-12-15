package com.aiinterview.v2.career.entity;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class StateMachineTest {

    // ---------- ApplicationStatus：主链向前跳级 + REJECTED/CLOSED 任意可进 + terminal 封闭 ----------

    @Test
    void 申请主链允许向前跳级() {
        assertThat(ApplicationStatus.WISHLIST.canTransitionTo(ApplicationStatus.APPLIED)).isTrue();
        assertThat(ApplicationStatus.WISHLIST.canTransitionTo(ApplicationStatus.INTERVIEWING)).isTrue();
        assertThat(ApplicationStatus.APPLIED.canTransitionTo(ApplicationStatus.OFFER)).isTrue();
        assertThat(ApplicationStatus.INTERVIEWING.canTransitionTo(ApplicationStatus.ACCEPTED)).isTrue();
    }

    @Test
    void 申请拒绝与关闭可从任意非terminal状态进入() {
        for (ApplicationStatus current : ApplicationStatus.values()) {
            if (current.isTerminal()) {
                continue;
            }
            assertThat(current.canTransitionTo(ApplicationStatus.REJECTED)).as("REJECTED from " + current).isTrue();
            assertThat(current.canTransitionTo(ApplicationStatus.CLOSED)).as("CLOSED from " + current).isTrue();
        }
    }

    @Test
    void 申请terminal状态不可再流转() {
        for (ApplicationStatus target : ApplicationStatus.values()) {
            assertThat(ApplicationStatus.ACCEPTED.canTransitionTo(target))
                    .as("ACCEPTED -> " + target).isFalse();
            assertThat(ApplicationStatus.REJECTED.canTransitionTo(target))
                    .as("REJECTED -> " + target).isFalse();
            assertThat(ApplicationStatus.CLOSED.canTransitionTo(target))
                    .as("CLOSED -> " + target).isFalse();
        }
    }

    @Test
    void 申请不允许回退与原位流转() {
        assertThat(ApplicationStatus.APPLIED.canTransitionTo(ApplicationStatus.WISHLIST)).isFalse();
        assertThat(ApplicationStatus.WISHLIST.canTransitionTo(ApplicationStatus.WISHLIST)).isFalse();
        assertThat(ApplicationStatus.INTERVIEWING.canTransitionTo(ApplicationStatus.APPLIED)).isFalse();
    }

    // ---------- RoundStatus / OfferStatus ----------

    @Test
    void 轮次仅允许计划到完成或取消() {
        assertThat(RoundStatus.PLANNED.canTransitionTo(RoundStatus.COMPLETED)).isTrue();
        assertThat(RoundStatus.PLANNED.canTransitionTo(RoundStatus.CANCELLED)).isTrue();
        assertThat(RoundStatus.PLANNED.canTransitionTo(RoundStatus.PLANNED)).isFalse();
        assertThat(RoundStatus.COMPLETED.canTransitionTo(RoundStatus.CANCELLED)).isFalse();
        assertThat(RoundStatus.CANCELLED.canTransitionTo(RoundStatus.PLANNED)).isFalse();
    }

    @Test
    void offer仅允许已收到到接受拒绝或过期() {
        assertThat(OfferStatus.RECEIVED.canTransitionTo(OfferStatus.ACCEPTED)).isTrue();
        assertThat(OfferStatus.RECEIVED.canTransitionTo(OfferStatus.DECLINED)).isTrue();
        assertThat(OfferStatus.RECEIVED.canTransitionTo(OfferStatus.EXPIRED)).isTrue();
        assertThat(OfferStatus.RECEIVED.canTransitionTo(OfferStatus.RECEIVED)).isFalse();
        assertThat(OfferStatus.ACCEPTED.canTransitionTo(OfferStatus.DECLINED)).isFalse();
        assertThat(OfferStatus.DECLINED.canTransitionTo(OfferStatus.ACCEPTED)).isFalse();
    }
}
