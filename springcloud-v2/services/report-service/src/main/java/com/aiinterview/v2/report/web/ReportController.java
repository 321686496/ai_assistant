package com.aiinterview.v2.report.web;

import com.aiinterview.v2.common.api.ApiPaths;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.security.UserContext;
import com.aiinterview.v2.report.service.ReportService;
import com.aiinterview.v2.report.service.ReportService.ReportView;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 面向 Web/App 的报告读取与重生成入口（面试详情页直接调用）。
 */
@RestController
@RequestMapping(ApiPaths.REPORTS)
public class ReportController {

    private final ReportService reportService;

    public ReportController(ReportService reportService) {
        this.reportService = reportService;
    }

    @GetMapping("/{interviewId}")
    public ApiResponse<ReportView> get(@PathVariable String interviewId) {
        String userId = UserContext.requireUserId();
        ReportView view = reportService.get(interviewId);
        if (view == null) {
            return ApiResponse.ok(null);
        }
        reportService.assertOwner(interviewId, userId);
        return ApiResponse.ok(view);
    }

    @PostMapping("/{interviewId}")
    public ApiResponse<ReportView> regenerate(@PathVariable String interviewId) {
        return ApiResponse.ok(reportService.generate(UserContext.requireUserId(), interviewId, true));
    }

    @PostMapping("/{interviewId}/regenerate")
    public ApiResponse<ReportView> regenerateAlias(@PathVariable String interviewId) {
        return regenerate(interviewId);
    }
}
