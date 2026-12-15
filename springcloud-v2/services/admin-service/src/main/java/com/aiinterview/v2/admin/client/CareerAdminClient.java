package com.aiinterview.v2.admin.client;

import com.aiinterview.v2.common.api.ApiResponse;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;

import java.util.Map;

/**
 * career-service 内部统计接口：管道只读统计（申请状态分布等）。
 */
@FeignClient(name = "career-service", path = "/internal/career")
public interface CareerAdminClient {

    @GetMapping("/stats")
    ApiResponse<Map<String, Object>> stats();
}
