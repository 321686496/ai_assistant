package com.aiinterview.v2.career.web;

import com.aiinterview.v2.career.dto.CompanyDtos.CompanyCommand;
import com.aiinterview.v2.career.dto.CompanyDtos.CompanyView;
import com.aiinterview.v2.career.service.CompanyService;
import com.aiinterview.v2.common.api.ApiPaths;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.security.UserContext;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping(ApiPaths.CAREER + "/companies")
public class CompanyController {

    private final CompanyService companyService;

    public CompanyController(CompanyService companyService) {
        this.companyService = companyService;
    }

    @GetMapping
    public ApiResponse<List<CompanyView>> list() {
        return ApiResponse.ok(companyService.list(UserContext.requireUserId()));
    }

    @PostMapping
    public ApiResponse<CompanyView> create(@Valid @RequestBody CompanyCommand command) {
        return ApiResponse.ok(companyService.create(UserContext.requireUserId(), command));
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Map<String, Object>> delete(@PathVariable String id) {
        companyService.delete(UserContext.requireUserId(), id);
        return ApiResponse.ok(Map.of("ok", true));
    }
}
