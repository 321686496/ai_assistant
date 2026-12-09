package com.aiinterview.v2.interview.service;

import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.interview.client.ReportClient;
import com.aiinterview.v2.interview.client.ReportClient.ExistsCommand;
import com.aiinterview.v2.interview.client.ReportClient.GenerateCommand;
import com.aiinterview.v2.interview.client.ReportClient.ReportPayload;
import feign.FeignException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * 报告服务的容错封装：报告服务不可用时降级为“无报告”，不影响面试主流程。
 */
@Component
public class ReportGateway {

    private static final Logger log = LoggerFactory.getLogger(ReportGateway.class);

    private final ReportClient client;

    public ReportGateway(ReportClient client) {
        this.client = client;
    }

    public Optional<ReportPayload> get(String interviewId) {
        try {
            ApiResponse<ReportPayload> response = client.get(interviewId);
            return response != null && response.success() ? Optional.ofNullable(response.data()) : Optional.empty();
        } catch (Exception e) {
            log.warn("查询报告失败 interviewId={}: {}", interviewId, e.getMessage());
            return Optional.empty();
        }
    }

    public Set<String> exists(List<String> interviewIds) {
        if (interviewIds == null || interviewIds.isEmpty()) {
            return Collections.emptySet();
        }
        try {
            ApiResponse<List<String>> response = client.exists(new ExistsCommand(interviewIds));
            if (response != null && response.success() && response.data() != null) {
                return new HashSet<>(response.data());
            }
        } catch (Exception e) {
            log.warn("批量查询报告失败: {}", e.getMessage());
        }
        return Collections.emptySet();
    }

    public ReportPayload generate(String userId, String interviewId, boolean force) {
        try {
            ApiResponse<ReportPayload> response = client.generate(new GenerateCommand(userId, interviewId, force));
            if (response == null || !response.success()) {
                String message = response == null || response.error() == null ? "报告生成失败" : response.error().message();
                throw BusinessException.badRequest("REPORT_FAILED", message);
            }
            return response.data();
        } catch (FeignException e) {
            if (e.status() == 402) {
                throw BusinessException.paymentRequired("INSUFFICIENT_CREDITS", "复盘报告额度不足");
            }
            if (e.status() == 400 || e.status() == 404) {
                throw BusinessException.badRequest("REPORT_FAILED", "报告生成失败");
            }
            throw new BusinessException(503, "REPORT_SERVICE_UNAVAILABLE", "报告服务暂不可用");
        }
    }

    /**
     * 面试结束后的自动报告（失败只记日志，由用户手动重试）。
     */
    public void generateQuietly(String userId, String interviewId) {
        try {
            generate(userId, interviewId, false);
        } catch (Exception e) {
            log.info("自动生成报告跳过 interviewId={}: {}", interviewId, e.getMessage());
        }
    }

    public void deleteQuietly(String interviewId) {
        try {
            client.delete(interviewId);
        } catch (Exception e) {
            log.warn("删除报告失败 interviewId={}: {}", interviewId, e.getMessage());
        }
    }
}
