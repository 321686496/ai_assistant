package com.aiinterview.v2.ai.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AiGatewayTest {

    @Test
    void extractsJsonFromFencedOutput() {
        String raw = "好的，结果如下：\n```json\n{\"total_score\": 82, \"strengths\": [\"结构清晰\"]}\n```\n希望有帮助";
        String json = JsonExtract.extract(raw);
        assertNotNull(json);
        assertTrue(json.startsWith("{"));
        assertTrue(json.endsWith("}"));
        assertTrue(json.contains("total_score"));
    }

    @Test
    void detectsQuestionHeuristically() {
        AiGateway.JudgeOutcome outcome = AiGateway.heuristicJudge("面试官: 请讲讲你在项目中遇到的最大挑战？");
        assertTrue(outcome.question());
        assertEquals("请讲讲你在项目中遇到的最大挑战？", outcome.questionText());
    }

    @Test
    void ignoresNonQuestionSpeech() {
        AiGateway.JudgeOutcome outcome = AiGateway.heuristicJudge("面试官: 好的，我们进入下一个环节。");
        assertFalse(outcome.question());
    }
}
