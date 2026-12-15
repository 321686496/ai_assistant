package com.aiinterview.v2.career.service;

import com.aiinterview.v2.career.dto.CompanyDtos.PositionView;
import com.aiinterview.v2.career.dto.PositionDtos.PositionCommand;
import com.aiinterview.v2.career.dto.PositionDtos.PositionUpdateCommand;
import com.aiinterview.v2.career.entity.Position;
import com.aiinterview.v2.career.repository.ApplicationRepository;
import com.aiinterview.v2.career.repository.CompanyRepository;
import com.aiinterview.v2.career.repository.PositionRepository;
import com.aiinterview.v2.common.error.BusinessException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PositionServiceTest {

    private static final String USER_ID = "u-1";

    private PositionRepository positions;
    private CompanyRepository companies;
    private ApplicationRepository applications;
    private PositionService positionService;

    @BeforeEach
    void setUp() {
        positions = mock(PositionRepository.class);
        companies = mock(CompanyRepository.class);
        applications = mock(ApplicationRepository.class);
        positionService = new PositionService(positions, companies, applications, new ObjectMapper());
    }

    @Test
    void 创建职位_可独立存在() {
        when(companies.findByIdAndUserId(null, USER_ID)).thenReturn(Optional.empty());
        when(positions.save(any())).thenAnswer(inv -> inv.getArgument(0));

        PositionView view = positionService.create(USER_ID,
                new PositionCommand(null, "Java 后端", "负责交易系统", "https://example.com/jd"));

        assertThat(view.title()).isEqualTo("Java 后端");
        assertThat(view.companyId()).isNull();
        assertThat(view.analysis()).isNull();
        assertThat(view.status()).isEqualTo("OPEN");
    }

    @Test
    void 挂靠不存在的公司返回404() {
        when(companies.findByIdAndUserId("c-404", USER_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> positionService.create(USER_ID,
                new PositionCommand("c-404", "Java 后端", null, null)))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(404);
                    assertThat(e.getCode()).isEqualTo("COMPANY_NOT_FOUND");
                });
    }

    @Test
    void attachAnalysis落库AI解析() {
        Position position = Position.create("p-1", USER_ID, null, "Java 后端", "JD 文本", null);
        when(positions.findByIdAndUserId("p-1", USER_ID)).thenReturn(Optional.of(position));
        when(positions.save(any())).thenAnswer(inv -> inv.getArgument(0));

        positionService.attachAnalysis("p-1", USER_ID,
                new ObjectMapper().createObjectNode().put("score", 80));

        assertThat(position.getAnalysisJson()).contains("\"score\":80");
    }

    @Test
    void 有关联申请时删除返回409() {
        Position position = Position.create("p-1", USER_ID, null, "Java 后端", null, null);
        when(positions.findByIdAndUserId("p-1", USER_ID)).thenReturn(Optional.of(position));
        when(applications.existsByPositionIdAndDeletedFalse("p-1")).thenReturn(true);

        assertThatThrownBy(() -> positionService.delete(USER_ID, "p-1"))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(409);
                    assertThat(e.getCode()).isEqualTo("POSITION_IN_USE");
                });
    }

    @Test
    void patch更新JD后旧解析被清空() {
        Position position = Position.create("p-1", USER_ID, null, "Java 后端", "旧JD", null);
        position.attachAnalysis("{\"score\":80}");
        when(positions.findByIdAndUserId("p-1", USER_ID)).thenReturn(Optional.of(position));

        positionService.update(USER_ID, "p-1", new PositionUpdateCommand(null, "新JD", null, null, null));

        assertThat(position.getJdText()).isEqualTo("新JD");
        assertThat(position.getAnalysisJson()).isNull();
    }
}
