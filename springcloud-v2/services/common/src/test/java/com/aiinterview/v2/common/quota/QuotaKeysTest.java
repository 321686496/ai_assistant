package com.aiinterview.v2.common.quota;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class QuotaKeysTest {

    @Test
    void 四个配额key的值与规格一致() {
        assertThat(QuotaKeys.RESUME_PARSE).isEqualTo("resumeParse");
        assertThat(QuotaKeys.OFFER_COMPARE).isEqualTo("offerCompare");
        assertThat(QuotaKeys.ONBOARDING_PLAN).isEqualTo("onboardingPlan");
        assertThat(QuotaKeys.AI_QUESTION_GEN).isEqualTo("aiQuestionGen");
    }

    @Test
    void all集合恰好包含四个key() {
        assertThat(QuotaKeys.ALL).containsExactlyInAnyOrder(
                "resumeParse", "offerCompare", "onboardingPlan", "aiQuestionGen");
    }
}
