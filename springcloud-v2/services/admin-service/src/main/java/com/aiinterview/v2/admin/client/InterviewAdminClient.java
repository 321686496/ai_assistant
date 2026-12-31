package com.aiinterview.v2.admin.client;

import com.aiinterview.v2.admin.dto.InterviewStats;
import com.aiinterview.v2.admin.dto.ScenarioCommand;
import com.aiinterview.v2.admin.dto.ScenarioView;
import com.aiinterview.v2.common.api.ApiResponse;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;
import java.util.Map;

/**
 * interview-service 内部接口：面试统计/详情与场景 CRUD。
 */
@FeignClient(name = "interview-service", path = "/internal")
public interface InterviewAdminClient {

    @GetMapping("/interviews/stats")
    ApiResponse<InterviewStats> stats();

    @GetMapping("/interviews/stats/daily")
    ApiResponse<Map<String, Long>> daily(@RequestParam("start") String start, @RequestParam("end") String end);

    @GetMapping("/interviews/{interviewId}")
    ApiResponse<JsonNode> detail(@PathVariable("interviewId") String interviewId);

    @GetMapping("/scenarios")
    ApiResponse<List<ScenarioView>> scenarios();

    @PostMapping("/scenarios")
    ApiResponse<ScenarioView> createScenario(@RequestBody ScenarioCommand command);

    @PatchMapping("/scenarios/{id}")
    ApiResponse<ScenarioView> updateScenario(@PathVariable("id") String id, @RequestBody ScenarioCommand command);

    @DeleteMapping("/scenarios/{id}")
    ApiResponse<Map<String, Object>> deleteScenario(@PathVariable("id") String id);
}
