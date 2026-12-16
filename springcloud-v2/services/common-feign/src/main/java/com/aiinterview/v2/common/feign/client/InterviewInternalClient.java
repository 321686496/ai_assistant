package com.aiinterview.v2.common.feign.client;

import com.aiinterview.v2.common.api.ApiResponse;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

/**
 * interview-service 对内契约（计划④新增，供全局智能体高危确认动作 create_mock_interview 消费）。
 * mockCreate 创建 LIVE 状态且携带 applicationId/roundId 的模拟面试；userId 必填显式归属。
 * 执行前 interview-service 侧做面试额度预检：余额不足返回 HTTP 402 INSUFFICIENT_QUOTA。
 * contextId 用于与各服务本地同名 interview-service 客户端（career-service 的 InterviewLinkClient、
 * report-service 的 InterviewClient 等）区分 Feign 配置 Bean，避免整包扫描时重复注册冲突。
 */
@FeignClient(name = "interview-service", contextId = "interviewInternalClient", path = "/internal/interviews")
public interface InterviewInternalClient {

    @PostMapping("/mock-create")
    ApiResponse<MockInterviewPayload> mockCreate(@RequestBody MockInterviewCommand command);

    /** title 缺省由服务端按时间生成；applicationId/roundId/scenarioId 均可空。 */
    record MockInterviewCommand(String userId, String applicationId, String roundId,
                                String scenarioId, String title) {
    }

    /** interviewId 可用于实时面试页 ws start 复用接入（计划④ Task 4）。 */
    record MockInterviewPayload(String interviewId, String title, String scenarioId,
                                String applicationId, String roundId, String status) {
    }
}
