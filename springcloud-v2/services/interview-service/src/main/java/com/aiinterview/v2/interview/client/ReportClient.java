package com.aiinterview.v2.interview.client;

import com.aiinterview.v2.common.api.ApiResponse;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

import java.time.Instant;
import java.util.List;

/**
 * 报告服务内部接口：查询、批量存在性、触发（重新）生成。
 */
@FeignClient(name = "report-service", path = "/internal/reports")
public interface ReportClient {

    @GetMapping("/{interviewId}")
    ApiResponse<ReportPayload> get(@PathVariable("interviewId") String interviewId);

    @PostMapping("/exists")
    ApiResponse<List<String>> exists(@RequestBody ExistsCommand command);

    @PostMapping("/generate")
    ApiResponse<ReportPayload> generate(@RequestBody GenerateCommand command);

    @DeleteMapping("/{interviewId}")
    ApiResponse<Void> delete(@PathVariable("interviewId") String interviewId);

    record ReportPayload(String status, Integer totalScore, JsonNode report, String error, Instant createdAt) {
    }

    record ExistsCommand(List<String> interviewIds) {
    }

    record GenerateCommand(String userId, String interviewId, boolean force) {
    }
}
