package com.aiinterview.v2.admin.client;

import com.aiinterview.v2.common.api.ApiResponse;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

import java.util.Map;

/**
 * report-service 内部接口，可选依赖：调用失败时由调用方静默降级。
 */
@FeignClient(name = "report-service", path = "/internal/reports")
public interface ReportAdminClient {

    @GetMapping("/stats")
    ApiResponse<Map<String, Long>> stats();

    @GetMapping("/{interviewId}")
    ApiResponse<JsonNode> get(@PathVariable("interviewId") String interviewId);
}
