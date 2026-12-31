package com.aiinterview.v2.report.web;

import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.report.service.ReportService;
import com.aiinterview.v2.report.service.ReportService.ReportView;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 服务间接口：interview-service 在面试结束时触发，admin 读取统计。
 */
@RestController
@RequestMapping("/internal/reports")
public class InternalReportController {

    private final ReportService reportService;

    public InternalReportController(ReportService reportService) {
        this.reportService = reportService;
    }

    @GetMapping("/stats")
    public ApiResponse<Map<String, Long>> stats() {
        return ApiResponse.ok(reportService.stats());
    }

    @GetMapping("/{interviewId}")
    public ApiResponse<ReportView> get(@PathVariable String interviewId) {
        return ApiResponse.ok(reportService.get(interviewId));
    }

    @PostMapping("/exists")
    public ApiResponse<List<String>> exists(@RequestBody List<String> interviewIds) {
        return ApiResponse.ok(reportService.existsReady(interviewIds));
    }

    @PostMapping("/generate")
    public ApiResponse<ReportView> generate(@RequestBody GenerateCommand command) {
        return ApiResponse.ok(reportService.generate(command.userId(), command.interviewId(),
                command.force()));
    }

    @DeleteMapping("/{interviewId}")
    public ApiResponse<Void> delete(@PathVariable String interviewId) {
        reportService.delete(interviewId);
        return ApiResponse.ok(null);
    }

    public record GenerateCommand(String userId, String interviewId, boolean force) {
    }
}
