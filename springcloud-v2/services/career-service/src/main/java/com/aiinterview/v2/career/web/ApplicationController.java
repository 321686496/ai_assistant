package com.aiinterview.v2.career.web;

import com.aiinterview.v2.career.dto.ApplicationDtos.ApplicationCommand;
import com.aiinterview.v2.career.dto.ApplicationDtos.ApplicationUpdateCommand;
import com.aiinterview.v2.career.dto.ApplicationDtos.ApplicationView;
import com.aiinterview.v2.career.service.ApplicationService;
import com.aiinterview.v2.common.api.ApiPaths;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.security.UserContext;
import jakarta.validation.Valid;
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

@RestController
@RequestMapping(ApiPaths.CAREER + "/applications")
public class ApplicationController {

    private final ApplicationService applicationService;

    public ApplicationController(ApplicationService applicationService) {
        this.applicationService = applicationService;
    }

    @GetMapping
    public ApiResponse<List<ApplicationView>> list() {
        return ApiResponse.ok(applicationService.list(UserContext.requireUserId()));
    }

    @PostMapping
    public ApiResponse<ApplicationView> create(@Valid @RequestBody ApplicationCommand command) {
        return ApiResponse.ok(applicationService.create(UserContext.requireUserId(), command));
    }

    @GetMapping("/{id}")
    public ApiResponse<ApplicationView> get(@PathVariable String id) {
        return ApiResponse.ok(applicationService.get(UserContext.requireUserId(), id));
    }

    @PatchMapping("/{id}")
    public ApiResponse<ApplicationView> update(@PathVariable String id,
                                               @RequestBody ApplicationUpdateCommand command) {
        return ApiResponse.ok(applicationService.update(UserContext.requireUserId(), id, command));
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Map<String, Object>> delete(@PathVariable String id) {
        applicationService.delete(UserContext.requireUserId(), id);
        return ApiResponse.ok(Map.of("ok", true));
    }

    // POST /{id}/rounds 在 Task 11 追加；POST /{id}/offers 在 Task 12 追加
}
