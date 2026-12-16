package com.aiinterview.v2.report.client;

import com.aiinterview.v2.common.api.ApiResponse;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

import java.util.List;
import java.util.Map;

/**
 * 读取面试详情（转写、参考答案、场景），用于生成复盘报告。
 */
@FeignClient(name = "interview-service", path = "/internal")
public interface InterviewClient {

    @GetMapping("/interviews/{interviewId}")
    ApiResponse<Detail> detail(@PathVariable("interviewId") String interviewId);

    @GetMapping("/scenarios/{id}")
    ApiResponse<ScenarioPayload> scenario(@PathVariable("id") String id);

    record Detail(InterviewPayload interview, List<UtterancePayload> utterances, List<AnswerPayload> answers,
                  List<Map<String, Object>> sources) {
    }

    record ScenarioPayload(String id, String title, List<Map<String, Object>> questions) {
    }

    record InterviewPayload(String id, String title, String status, String scenarioId, double durationSec,
                            String applicationId) {
    }

    record UtterancePayload(String id, int seq, String speaker, String text, int startMs, int endMs) {
    }

    record AnswerPayload(String id, String questionText, String answerText, int latencyMs) {
    }
}
