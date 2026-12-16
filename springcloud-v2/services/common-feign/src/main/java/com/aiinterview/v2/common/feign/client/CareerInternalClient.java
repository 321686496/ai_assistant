package com.aiinterview.v2.common.feign.client;

import com.aiinterview.v2.common.api.ApiResponse;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * career-service 对内只读契约：全局智能体工具（get_position / get_resume_profile /
 * get_application_status）与后台管道统计消费。userId 为必传查询参数——内部调用不经过
 * 网关身份链路，必须显式指定数据归属用户，越权或不存在一律 404。
 */
@FeignClient(name = "career-service", path = "/internal/career")
public interface CareerInternalClient {

    @GetMapping("/positions/{positionId}")
    ApiResponse<CareerPositionPayload> position(@PathVariable("positionId") String positionId,
                                                @RequestParam("userId") String userId);

    @GetMapping("/resumes/{resumeId}/profile")
    ApiResponse<CareerResumeProfilePayload> resumeProfile(@PathVariable("resumeId") String resumeId,
                                                          @RequestParam("userId") String userId);

    @GetMapping("/applications/{applicationId}/status")
    ApiResponse<CareerApplicationStatusPayload> applicationStatus(@PathVariable("applicationId") String applicationId,
                                                                  @RequestParam("userId") String userId);

    /** 管道只读统计（申请状态分布等），admin 后台消费，无需 userId。 */
    @GetMapping("/stats")
    ApiResponse<Map<String, Object>> stats();

    /**
     * 全部申请摘要列表（计划④ get_application_status 工具不传 applicationId 时消费），
     * 按 updatedAt 倒序；nextRound* 为最早的 PLANNED 轮次（无则 null）。
     */
    @GetMapping("/application-summaries")
    ApiResponse<List<CareerApplicationSummaryPayload>> applicationSummaries(@RequestParam("userId") String userId);

    /** analysis 为 AI 解析 JSON（可空节点）。 */
    record CareerPositionPayload(String id, String userId, String companyId, String companyName,
                                 String title, String jdText, JsonNode analysis, String status) {
    }

    /** profile 为 AI 解析档案 JSON（可空节点，未解析完成时为 null）。 */
    record CareerResumeProfilePayload(String id, String userId, int version, String filename,
                                      String status, JsonNode profile) {
    }

    /** 申请进度聚合：申请 + 所属职位 + 轮次 + Offer，供智能体回答"申请进展到哪一步"。 */
    record CareerApplicationStatusPayload(String id, String status, String expectedSalary, Instant appliedAt,
                                          CareerPositionPayload position,
                                          List<CareerRoundPayload> rounds,
                                          List<CareerOfferPayload> offers) {
    }

    record CareerRoundPayload(String id, String roundType, String status, Instant scheduledAt,
                              String locationOrLink, JsonNode briefing) {
    }

    record CareerOfferPayload(String id, String status, String baseSalary, String bonus, String equity,
                              String location, Instant receivedAt, Instant deadlineAt) {
    }

    /** roundCount 为未删除轮次总数；companyName/positionTitle 在关联缺失时为 null。 */
    record CareerApplicationSummaryPayload(String id, String status, String companyName, String positionTitle,
                                           Instant updatedAt, int roundCount, String nextRoundType,
                                           Instant nextRoundScheduledAt) {
    }
}
