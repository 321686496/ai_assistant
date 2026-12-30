package com.aiinterview.v2.admin.client;

import com.aiinterview.v2.common.api.ApiResponse;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

import java.util.Map;

/**
 * career-service 内部接口：管道只读统计（申请状态分布等）与公共公司字典维护。
 */
@FeignClient(name = "career-service", path = "/internal/career")
public interface CareerAdminClient {

    @GetMapping("/stats")
    ApiResponse<Map<String, Object>> stats();

    @GetMapping("/global-companies")
    ApiResponse<JsonNode> globalCompanies();

    @PostMapping("/global-companies")
    ApiResponse<JsonNode> createGlobalCompany(@RequestBody JsonNode body);

    @DeleteMapping("/global-companies/{id}")
    ApiResponse<Map<String, Object>> deleteGlobalCompany(@PathVariable("id") String id);
}
