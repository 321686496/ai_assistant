package com.aiinterview.v2.career.client;

import com.aiinterview.v2.common.api.ApiResponse;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

import java.util.Map;

/**
 * interview-service 内部契约：申请删除时解除面试关联（面试记录保留，仅置空引用）。
 * 内部令牌由 common-feign InternalFeignAutoConfiguration 统一注入。
 */
@FeignClient(name = "interview-service", path = "/internal")
public interface InterviewLinkClient {

    @PostMapping("/interviews/detach-application")
    ApiResponse<Map<String, Object>> detachApplication(@RequestBody DetachCommand command);

    record DetachCommand(String applicationId) {
    }
}
