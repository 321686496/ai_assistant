package com.aiinterview.v2.career.service;

import com.aiinterview.v2.career.dto.CompanyDtos.CompanyCommand;
import com.aiinterview.v2.career.dto.CompanyDtos.CompanyView;
import com.aiinterview.v2.career.entity.Company;
import com.aiinterview.v2.career.repository.ApplicationRepository;
import com.aiinterview.v2.career.repository.CompanyRepository;
import com.aiinterview.v2.common.error.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CompanyServiceTest {

    private static final String USER_ID = "u-1";

    private CompanyRepository companies;
    private ApplicationRepository applications;
    private CompanyService companyService;

    @BeforeEach
    void setUp() {
        companies = mock(CompanyRepository.class);
        applications = mock(ApplicationRepository.class);
        companyService = new CompanyService(companies, applications);
    }

    @Test
    void 创建公司返回视图() {
        when(companies.save(any())).thenAnswer(inv -> inv.getArgument(0));

        CompanyView view = companyService.create(USER_ID,
                new CompanyCommand("字节跳动", "互联网", "10000人以上", "https://bytedance.com", "心仪公司"));

        assertThat(view.name()).isEqualTo("字节跳动");
        assertThat(view.industry()).isEqualTo("互联网");
    }

    @Test
    void 空名创建返回400() {
        assertThatThrownBy(() -> companyService.create(USER_ID,
                new CompanyCommand("  ", null, null, null, null)))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(400);
                    assertThat(e.getCode()).isEqualTo("EMPTY_NAME");
                });
    }

    @Test
    void 他人或不存在公司返回404() {
        when(companies.findByIdAndUserId("c-1", USER_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> companyService.delete(USER_ID, "c-1"))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(404);
                    assertThat(e.getCode()).isEqualTo("COMPANY_NOT_FOUND");
                });
    }

    @Test
    void 有关联申请时删除返回409() {
        Company company = Company.create("c-1", USER_ID, "字节跳动", null, null, null, null);
        when(companies.findByIdAndUserId("c-1", USER_ID)).thenReturn(Optional.of(company));
        when(applications.existsByCompanyIdAndDeletedFalse("c-1")).thenReturn(true);

        assertThatThrownBy(() -> companyService.delete(USER_ID, "c-1"))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(409);
                    assertThat(e.getCode()).isEqualTo("COMPANY_IN_USE");
                });
        verify(companies).findByIdAndUserId("c-1", USER_ID);
    }

    @Test
    void 无关联申请时删除成功() {
        Company company = Company.create("c-1", USER_ID, "字节跳动", null, null, null, null);
        when(companies.findByIdAndUserId("c-1", USER_ID)).thenReturn(Optional.of(company));
        when(applications.existsByCompanyIdAndDeletedFalse("c-1")).thenReturn(false);
        when(companies.findByUserIdOrderByCreatedAtDesc(USER_ID)).thenReturn(List.of());

        companyService.delete(USER_ID, "c-1");

        verify(companies).delete(company);
    }

    @Test
    void 同名公司创建幂等返回已有() {
        Company existing = Company.create("c-1", USER_ID, "字节跳动", null, null, null, null);
        when(companies.findByNameAndUserId("字节跳动", USER_ID)).thenReturn(Optional.of(existing));

        CompanyView view = companyService.create(USER_ID,
                new CompanyCommand(" 字节跳动 ", "互联网", null, null, null));

        assertThat(view.id()).isEqualTo("c-1");
        assertThat(view.global()).isFalse();
        verify(companies, org.mockito.Mockito.never()).save(any());
    }

    @Test
    void 列表合并公共公司并过滤已收录同名() {
        Company own = Company.create("c-1", USER_ID, "字节跳动", null, null, null, null);
        Company globalA = Company.createGlobal("g-1", "字节跳动", "互联网", null, null, null);
        Company globalB = Company.createGlobal("g-2", "腾讯", "互联网", null, null, null);
        when(companies.findByUserIdOrderByCreatedAtDesc(USER_ID)).thenReturn(List.of(own));
        when(companies.findByIsGlobalTrueOrderByNameAsc()).thenReturn(List.of(globalA, globalB));

        List<CompanyView> views = companyService.list(USER_ID);

        assertThat(views).extracting(CompanyView::name).containsExactly("字节跳动", "腾讯");
        assertThat(views).extracting(CompanyView::global).containsExactly(false, true);
        assertThat(views.get(1).id()).isEqualTo("g-2");
    }

    @Test
    void 管理端创建公共公司并拒绝重名() {
        when(companies.save(any())).thenAnswer(inv -> inv.getArgument(0));

        CompanyView created = companyService.createGlobal(
                new CompanyCommand(" 美团 ", "互联网", null, null, null));

        assertThat(created.name()).isEqualTo("美团");
        assertThat(created.global()).isTrue();

        when(companies.findByNameAndIsGlobalTrue("美团")).thenReturn(Optional.of(Company.createGlobal("g-1", "美团", null, null, null, null)));
        assertThatThrownBy(() -> companyService.createGlobal(new CompanyCommand("美团", null, null, null, null)))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(409);
                    assertThat(e.getCode()).isEqualTo("COMPANY_EXISTS");
                });
    }

    @Test
    void 管理端可删除公共公司() {
        Company global = Company.createGlobal("g-1", "腾讯", null, null, null, null);
        when(companies.findByIdAndIsGlobalTrue("g-1")).thenReturn(Optional.of(global));
        when(applications.existsByCompanyIdAndDeletedFalse("g-1")).thenReturn(false);

        companyService.deleteGlobal("g-1");

        verify(companies).delete(global);
    }

    @Test
    void 普通用户无法删除公共公司() {
        when(companies.findByIdAndUserId("g-1", USER_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> companyService.delete(USER_ID, "g-1"))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(404);
                    assertThat(e.getCode()).isEqualTo("COMPANY_NOT_FOUND");
                });
    }
}
