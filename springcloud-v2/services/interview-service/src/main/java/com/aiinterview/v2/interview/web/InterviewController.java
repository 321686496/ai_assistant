package com.aiinterview.v2.interview.web;

import com.aiinterview.v2.common.api.ApiPaths;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.security.UserContext;
import com.aiinterview.v2.interview.dto.InterviewDetailView;
import com.aiinterview.v2.interview.dto.InterviewView;
import com.aiinterview.v2.interview.service.InterviewService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 面试历史 / 详情 / 音频 / 报告接口，契约与原版保持一致。
 */
@RestController
@RequestMapping(ApiPaths.INTERVIEWS)
public class InterviewController {

    private final InterviewService interviewService;

    public InterviewController(InterviewService interviewService) {
        this.interviewService = interviewService;
    }

    @PostMapping("/precheck")
    public ApiResponse<Map<String, Object>> precheck() {
        interviewService.precheck(UserContext.requireUserId());
        return ApiResponse.ok(Map.of("ok", true));
    }

    @GetMapping
    public ApiResponse<List<InterviewView>> list() {
        return ApiResponse.ok(interviewService.list(UserContext.requireUserId()));
    }

    @GetMapping("/{interviewId}")
    public ApiResponse<InterviewDetailView> detail(@PathVariable String interviewId) {
        return ApiResponse.ok(interviewService.detail(UserContext.requireUserId(), interviewId));
    }

    @PatchMapping("/{interviewId}")
    public ApiResponse<Map<String, Object>> rename(@PathVariable String interviewId,
                                                   @Valid @RequestBody RenameRequest request) {
        interviewService.rename(UserContext.requireUserId(), interviewId, request.title());
        return ApiResponse.ok(Map.of("ok", true));
    }

    @DeleteMapping("/{interviewId}")
    public ApiResponse<Map<String, Object>> delete(@PathVariable String interviewId) {
        interviewService.delete(UserContext.requireUserId(), interviewId);
        return ApiResponse.ok(Map.of("ok", true));
    }

    @GetMapping("/{interviewId}/audio")
    public ResponseEntity<Resource> audio(@PathVariable String interviewId) {
        Resource resource = interviewService.audio(UserContext.requireUserId(), interviewId);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("audio/wav"))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"interview_" + interviewId + ".wav\"")
                .body(resource);
    }

    @GetMapping("/{interviewId}/report")
    public ApiResponse<Map<String, Object>> report(@PathVariable String interviewId) {
        return ApiResponse.ok(interviewService.report(UserContext.requireUserId(), interviewId));
    }

    @PostMapping("/{interviewId}/report")
    public ApiResponse<Map<String, Object>> regenerateReport(@PathVariable String interviewId) {
        return ApiResponse.ok(interviewService.regenerateReport(UserContext.requireUserId(), interviewId));
    }

    @PostMapping("/{interviewId}/mark-speaker")
    public ApiResponse<Map<String, Object>> markSpeaker(@PathVariable String interviewId,
                                                        @RequestBody MarkSpeakerRequest request) {
        interviewService.markSpeaker(UserContext.requireUserId(), interviewId,
                request.utterance_ids(), request.speaker());
        return ApiResponse.ok(Map.of("ok", true));
    }

    public record RenameRequest(@NotBlank @Size(max = 255) String title) {
    }

    public record MarkSpeakerRequest(List<String> utterance_ids, String speaker) {
    }
}
