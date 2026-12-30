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

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * 公司字典：用户自维护 + 管理端预置公共公司；删除前校验无未删除申请引用。
 * 公共公司不直接作为申请归属，用户选用时由前端调用 create 复制为个人公司。
 */
@Service
public class CompanyService {

    private final CompanyRepository companies;
    private final ApplicationRepository applications;

    public CompanyService(CompanyRepository companies, ApplicationRepository applications) {
        this.companies = companies;
        this.applications = applications;
    }

    /** 个人公司 + 尚未加入个人字典的公共公司（同名以个人公司为准）。 */
    @Transactional(readOnly = true)
    public List<CompanyView> list(String userId) {
        List<Company> own = companies.findByUserIdOrderByCreatedAtDesc(userId);
        List<CompanyView> result = new ArrayList<>(own.size());
        Set<String> names = new HashSet<>();
        for (Company company : own) {
            result.add(CompanyView.of(company));
            names.add(normalizeName(company.getName()));
        }
        for (Company global : companies.findByIsGlobalTrueOrderByNameAsc()) {
            if (names.add(normalizeName(global.getName()))) {
                result.add(CompanyView.of(global));
            }
        }
        return result;
    }

    /** 同名公司幂等返回已有记录，避免用户输入或选用公共公司时产生重复字典项。 */
    @Transactional
    public CompanyView create(String userId, CompanyCommand command) {
        String name = requireName(command);
        return companies.findByNameAndUserId(name, userId)
                .map(CompanyView::of)
                .orElseGet(() -> CompanyView.of(companies.save(
                        Company.create(UUID.randomUUID().toString(), userId, name,
                                command.industry(), command.size(), command.website(), command.notes()))));
    }

    @Transactional
    public void delete(String userId, String companyId) {
        Company company = requireOwned(userId, companyId);
        if (applications.existsByCompanyIdAndDeletedFalse(companyId)) {
            throw BusinessException.conflict("COMPANY_IN_USE", "公司存在关联的申请，无法删除");
        }
        companies.delete(company);
    }

    // ---------- 管理端公共公司字典 ----------

    @Transactional(readOnly = true)
    public List<CompanyView> listGlobal() {
        return companies.findByIsGlobalTrueOrderByNameAsc().stream().map(CompanyView::of).toList();
    }

    @Transactional
    public CompanyView createGlobal(CompanyCommand command) {
        String name = requireName(command);
        if (companies.findByNameAndIsGlobalTrue(name).isPresent()) {
            throw BusinessException.conflict("COMPANY_EXISTS", "公共公司已存在：" + name);
        }
        return CompanyView.of(companies.save(
                Company.createGlobal(UUID.randomUUID().toString(), name,
                        command.industry(), command.size(), command.website(), command.notes())));
    }

    @Transactional
    public void deleteGlobal(String companyId) {
        Company company = companies.findByIdAndIsGlobalTrue(companyId)
                .orElseThrow(() -> BusinessException.notFound("COMPANY_NOT_FOUND", "公共公司不存在"));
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

    private static String requireName(CompanyCommand command) {
        if (command == null || command.name() == null || command.name().isBlank()) {
            throw BusinessException.badRequest("EMPTY_NAME", "公司名称不能为空");
        }
        return command.name().trim();
    }

    private static String normalizeName(String name) {
        return name == null ? "" : name.trim().toLowerCase(Locale.ROOT);
    }
}
