package com.aiinterview.v2.admin;

import com.aiinterview.v2.admin.client.CareerAdminClient;
import com.aiinterview.v2.common.api.ApiPaths;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.security.UserContext;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 管理端公共公司字典：仅管理员可维护，用户端公司下拉自动展示尚未收录的公共公司。
 */
@RestController
@RequestMapping(ApiPaths.ADMIN + "/companies")
public class AdminCompaniesController {

    private final CareerAdminClient careerAdminClient;

    public AdminCompaniesController(CareerAdminClient careerAdminClient) {
        this.careerAdminClient = careerAdminClient;
    }

    @GetMapping
    public ApiResponse<JsonNode> list() {
        UserContext.requirePermission(com.aiinterview.v2.common.security.AdminPermission.COMPANIES_READ);
        return careerAdminClient.globalCompanies();
    }

    @PostMapping
    public ApiResponse<JsonNode> create(@RequestBody JsonNode body) {
        UserContext.requirePermission(com.aiinterview.v2.common.security.AdminPermission.COMPANIES_WRITE);
        return careerAdminClient.createGlobalCompany(body);
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Map<String, Object>> delete(@PathVariable String id) {
        UserContext.requirePermission(com.aiinterview.v2.common.security.AdminPermission.COMPANIES_WRITE);
        return careerAdminClient.deleteGlobalCompany(id);
    }
}
