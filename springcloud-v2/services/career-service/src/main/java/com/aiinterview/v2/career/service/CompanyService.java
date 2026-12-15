package com.aiinterview.v2.career.service;

import com.aiinterview.v2.career.dto.CompanyDtos.CompanyCommand;
import com.aiinterview.v2.career.dto.CompanyDtos.CompanyView;
import com.aiinterview.v2.career.entity.Company;
import com.aiinterview.v2.career.repository.ApplicationRepository;
import com.aiinterview.v2.career.repository.CompanyRepository;
import com.aiinterview.v2.common.error.BusinessException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

/**
 * 公司字典：用户自维护；删除前校验无未删除申请引用。
 */
@Service
public class CompanyService {

    private final CompanyRepository companies;
    private final ApplicationRepository applications;

    public CompanyService(CompanyRepository companies, ApplicationRepository applications) {
        this.companies = companies;
        this.applications = applications;
    }

    @Transactional(readOnly = true)
    public List<CompanyView> list(String userId) {
        return companies.findByUserIdOrderByCreatedAtDesc(userId).stream().map(CompanyView::of).toList();
    }

    @Transactional
    public CompanyView create(String userId, CompanyCommand command) {
        if (command.name() == null || command.name().isBlank()) {
            throw BusinessException.badRequest("EMPTY_NAME", "公司名称不能为空");
        }
        Company company = Company.create(UUID.randomUUID().toString(), userId, command.name().trim(),
                command.industry(), command.size(), command.website(), command.notes());
        return CompanyView.of(companies.save(company));
    }

    @Transactional
    public void delete(String userId, String companyId) {
        Company company = requireOwned(userId, companyId);
        if (applications.existsByCompanyIdAndDeletedFalse(companyId)) {
            throw BusinessException.conflict("COMPANY_IN_USE", "公司存在关联的申请，无法删除");
        }
        companies.delete(company);
    }

    /** Task 11 briefing 的公司上下文（只取喂给 AI 的必要字段，可空）。 */
    @Transactional(readOnly = true)
    public JsonNode infoNode(String userId, String companyId) {
        if (companyId == null || companyId.isBlank()) {
            return null;
        }
        Company company = requireOwned(userId, companyId);
        ObjectNode node = JsonNodeFactory.instance.objectNode();
        node.put("name", company.getName());
        node.put("industry", company.getIndustry());
        node.put("size", company.getSize());
        node.put("website", company.getWebsite());
        return node;
    }

    @Transactional(readOnly = true)
    public Company requireOwned(String userId, String companyId) {
        return companies.findByIdAndUserId(companyId, userId)
                .orElseThrow(() -> BusinessException.notFound("COMPANY_NOT_FOUND", "公司不存在"));
    }
}
