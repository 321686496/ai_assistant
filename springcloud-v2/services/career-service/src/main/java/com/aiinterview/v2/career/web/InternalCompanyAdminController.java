package com.aiinterview.v2.career.web;

import com.aiinterview.v2.career.dto.CompanyDtos.CompanyCommand;
import com.aiinterview.v2.career.dto.CompanyDtos.CompanyView;
import com.aiinterview.v2.career.service.CompanyService;
import com.aiinterview.v2.common.api.ApiResponse;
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
 * 管理端公共公司字典的内部接口，由 InternalAuthFilter 保护 /internal/**，
 * 经 admin-service 的 CareerAdminClient 调用（AdminController 侧校验管理员身份）。
 */
@RestController
@RequestMapping("/internal/career")
public class InternalCompanyAdminController {

    private final CompanyService companyService;

    public InternalCompanyAdminController(CompanyService companyService) {
        this.companyService = companyService;
    }

    @GetMapping("/global-companies")
    public ApiResponse<List<CompanyView>> globalCompanies() {
        return ApiResponse.ok(companyService.listGlobal());
    }

    @PostMapping("/global-companies")
    public ApiResponse<CompanyView> createGlobalCompany(@RequestBody CompanyCommand command) {
        return ApiResponse.ok(companyService.createGlobal(command));
    }

    @DeleteMapping("/global-companies/{id}")
    public ApiResponse<Map<String, Object>> deleteGlobalCompany(@PathVariable String id) {
        companyService.deleteGlobal(id);
        return ApiResponse.ok(Map.of("ok", true));
    }
}
