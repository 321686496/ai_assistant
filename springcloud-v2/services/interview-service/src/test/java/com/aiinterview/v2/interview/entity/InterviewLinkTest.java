package com.aiinterview.v2.interview.entity;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class InterviewLinkTest {

    @Test
    void 不传关联字段时保持旧版行为() {
        Interview interview = Interview.start("i-1", "u-1", "模拟面试", "s-1");
        assertThat(interview.getApplicationId()).isNull();
        assertThat(interview.getRoundId()).isNull();
        assertThat(interview.getStatus()).isEqualTo("LIVE");
        assertThat(interview.getScenarioId()).isEqualTo("s-1");
    }

    @Test
    void start重载携带申请与轮次关联() {
        Interview interview = Interview.start("i-1", "u-1", "模拟面试", "s-1", "app-1", "round-1");
        assertThat(interview.getApplicationId()).isEqualTo("app-1");
        assertThat(interview.getRoundId()).isEqualTo("round-1");
    }

    @Test
    void 空白关联值归一化为null() {
        Interview interview = Interview.start("i-1", "u-1", "模拟面试", "s-1", "  ", "");
        assertThat(interview.getApplicationId()).isNull();
        assertThat(interview.getRoundId()).isNull();
    }

    @Test
    void detach解除关联后字段为null() {
        Interview interview = Interview.start("i-1", "u-1", "模拟面试", "s-1", "app-1", "round-1");
        interview.finish("FINISHED", Instant.now(), 120, 1024);
        interview.detachApplication();
        assertThat(interview.getApplicationId()).isNull();
        assertThat(interview.getRoundId()).isNull();
        // 已结束状态与计费不受影响（向后兼容回归）
        assertThat(interview.getStatus()).isEqualTo("FINISHED");
        assertThat(interview.getMinutesBilled()).isEqualTo(2);
    }
}
