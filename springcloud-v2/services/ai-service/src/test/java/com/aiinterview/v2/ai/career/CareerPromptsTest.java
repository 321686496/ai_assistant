package com.aiinterview.v2.ai.career;

import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 5 个提示词模板的存在性与 schema 关键字校验：输出 JSON 字段名是
 * 计划⑤ Web 渲染与 career 落库的合同，模板丢失或字段漂移立即失败。
 */
class CareerPromptsTest {

    @Test
    void resumeParse模板存在且包含profileSchema关键字() {
        String prompt = load("resume-parse");
        assertThat(prompt).contains("summary", "education", "experiences", "projects", "skills",
                "highlights", "riskPoints");
    }

    @Test
    void jdAnalysis模板存在且包含analysisSchema关键字() {
        String prompt = load("jd-analysis");
        assertThat(prompt).contains("positionTitle", "responsibilities", "requirements", "techStack",
                "focusPoints", "salaryClues", "matchScore", "gaps");
    }

    @Test
    void roundBriefing模板存在且包含briefingSchema关键字() {
        String prompt = load("round-briefing");
        assertThat(prompt).contains("companyOverview", "predictedQuestions", "selfIntroPoints",
                "weaknessMitigation", "questionsToAsk");
    }

    @Test
    void offerCompare模板存在且包含对比Schema关键字() {
        String prompt = load("offer-compare");
        assertThat(prompt).contains("verdict", "offers", "offerId", "comparison", "risks", "advice");
    }

    @Test
    void onboardingPlan模板存在且锁定checklist与goals顶层键() {
        String prompt = load("onboarding-plan");
        assertThat(prompt).contains("checklist", "goals", "\"30\"", "\"60\"", "\"90\"", "successCriteria");
    }

    private String load(String skillName) {
        try (InputStream stream = CareerPromptsTest.class.getResourceAsStream("/skills/" + skillName + ".md")) {
            assertThat(stream).as("缺少提示词模板 /skills/%s.md", skillName).isNotNull();
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (java.io.IOException e) {
            throw new IllegalStateException("读取提示词模板失败：" + skillName, e);
        }
    }
}
