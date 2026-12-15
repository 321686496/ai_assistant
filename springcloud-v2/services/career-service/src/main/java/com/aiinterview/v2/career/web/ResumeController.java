package com.aiinterview.v2.career.web;

import com.aiinterview.v2.career.dto.ResumeDtos.ResumeView;
import com.aiinterview.v2.career.service.CareerAiGateway.AiCallResult;
import com.aiinterview.v2.career.service.ResumeParseService;
import com.aiinterview.v2.career.service.ResumeService;
import com.aiinterview.v2.common.api.ApiPaths;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.security.UserContext;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping(ApiPaths.CAREER + "/resumes")
public class ResumeController {

    private final ResumeService resumeService;
    private final ResumeParseService resumeParseService;

    public ResumeController(ResumeService resumeService, ResumeParseService resumeParseService) {
        this.resumeService = resumeService;
        this.resumeParseService = resumeParseService;
    }

    @GetMapping
    public ApiResponse<List<ResumeView>> list() {
        return ApiResponse.ok(resumeService.list(UserContext.requireUserId()));
    }

    /** multipart：file 必填；requestId 可选（幂等键，缺省取 traceId/UUID）。 */
    @PostMapping
    public ApiResponse<ResumeView> upload(@RequestParam("file") MultipartFile file,
                                         @RequestParam(value = "requestId", required = false) String requestId) {
        return ApiResponse.ok(resumeService.upload(UserContext.requireUserId(), file, requestId));
    }

    @GetMapping("/{id}")
    public ApiResponse<ResumeView> get(@PathVariable String id) {
        return ApiResponse.ok(resumeService.get(UserContext.requireUserId(), id));
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Map<String, Object>> delete(@PathVariable String id) {
        resumeService.delete(UserContext.requireUserId(), id);
        return ApiResponse.ok(Map.of("ok", true));
    }

    @GetMapping("/{id}/file")
    public ResponseEntity<byte[]> file(@PathVariable String id) {
        ResumeView view = resumeService.get(UserContext.requireUserId(), id);
        byte[] bytes = resumeService.file(UserContext.requireUserId(), id);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType("pdf".equals(view.fileType())
                ? MediaType.APPLICATION_PDF : MediaType.APPLICATION_OCTET_STREAM);
        headers.setContentDisposition(ContentDisposition.attachment()
                .filename(view.filename(), StandardCharsets.UTF_8).build());
        return ResponseEntity.ok().headers(headers).body(bytes);
    }

    /** AI 档案重试（规格第 9 节：失败可重试）；重新扣 1 次 resumeParse 配额。 */
    @PostMapping("/{id}/analyze")
    public ApiResponse<Map<String, Object>> analyze(@PathVariable String id,
                                                    @RequestParam(value = "requestId", required = false) String requestId) {
        AiCallResult result = resumeParseService.reanalyze(UserContext.requireUserId(), id, requestId);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("generated", result.generated());
        body.put("profile", result.payload());
        body.put("error", result.error());
        return ApiResponse.ok(body);
    }
}
