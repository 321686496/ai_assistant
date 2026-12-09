package com.aiinterview.v2.knowledge.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KeywordScorerTest {

    @Test
    void fullMatchScoresOne() {
        double score = KeywordScorer.score("Spring 后端", "技能", "熟悉 Spring 后端开发");
        assertEquals(1.0, score, 0.0001);
    }

    @Test
    void partialMatchScoresProportionally() {
        double score = KeywordScorer.score("Spring 后端", "技能", "熟悉后端开发");
        assertEquals(0.5, score, 0.0001);
    }

    @Test
    void headingHitBoostsScore() {
        double withHeading = KeywordScorer.score("Spring 后端", "Spring 技能", "熟悉后端开发");
        double withoutHeading = KeywordScorer.score("Spring 后端", "", "熟悉后端开发");
        assertTrue(withHeading > withoutHeading);
    }

    @Test
    void blankQueryScoresZero() {
        assertEquals(0, KeywordScorer.score(null, "技能", "内容"));
        assertEquals(0, KeywordScorer.score("  ", "技能", "内容"));
    }
}
