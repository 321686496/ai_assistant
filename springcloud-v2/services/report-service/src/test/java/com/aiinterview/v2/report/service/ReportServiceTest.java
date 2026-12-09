package com.aiinterview.v2.report.service;

import com.aiinterview.v2.report.client.InterviewClient.AnswerPayload;
import com.aiinterview.v2.report.client.InterviewClient.UtterancePayload;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReportServiceTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void extractsJsonFromCodeFence() throws Exception {
        JsonNode node = ReportJson.extract(mapper, """
                好的，评估如下：
                ```json
                {"total_score": 82, "strengths": ["结构清晰"]}
                ```
                以上。
                """);
        assertEquals(82, node.path("total_score").asInt());
        assertEquals("结构清晰", node.path("strengths").get(0).asText());
    }

    @Test
    void rejectsOutputWithoutJson() {
        assertThrows(Exception.class, () -> ReportJson.extract(mapper, "抱歉，我无法评估"));
    }

    @Test
    void formatsTranscriptWithTimestampsAndSpeaker() {
        String transcript = ReportService.formatTranscript(List.of(
                new UtterancePayload("u1", 1, "interviewer", "请介绍一次性能优化", 65_000, 70_000),
                new UtterancePayload("u2", 2, "me", "我把接口耗时降到 50ms", 70_000, 90_000)
        ), 10_000);
        assertTrue(transcript.contains("[01:05][面试官] 请介绍一次性能优化"));
        assertTrue(transcript.contains("[01:10][我] 我把接口耗时降到 50ms"));
    }

    @Test
    void collectsQuestionsFromAnswersAndInterviewer() {
        List<String> questions = ReportService.collectQuestions(
                List.of(new AnswerPayload("a1", "什么是索引下推？", "……", 120)),
                List.of(new UtterancePayload("u1", 1, "interviewer", "讲讲你做的项目", 0, 1000),
                        new UtterancePayload("u2", 2, "me", "好的", 1000, 2000)));
        assertEquals(List.of("什么是索引下推？", "讲讲你做的项目"), questions);
    }
}
