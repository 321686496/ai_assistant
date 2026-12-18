package com.aiinterview.v2.career.service;

import com.aiinterview.v2.career.dto.CompanyDtos.PositionView;
import com.aiinterview.v2.career.dto.PositionDtos.PositionCommand;
import com.aiinterview.v2.career.dto.PositionDtos.PositionUpdateCommand;
import com.aiinterview.v2.career.entity.Position;
import com.aiinterview.v2.career.repository.ApplicationRepository;
import com.aiinterview.v2.career.repository.CompanyRepository;
import com.aiinterview.v2.career.repository.PositionRepository;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.common.feign.client.AiCareerClient;
import com.aiinterview.v2.common.feign.client.AiCareerClient.JdAnalysisCommand;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Optional;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PositionServiceTest {

    private static final String USER_ID = "u-1";

    private PositionRepository positions;
    private CompanyRepository companies;
    private ApplicationRepository applications;
    private AiCareerClient aiCareerClient;
    private CareerAiGateway aiGateway;
    private PositionService positionService;
    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        positions = mock(PositionRepository.class);
        companies = mock(CompanyRepository.class);
        applications = mock(ApplicationRepository.class);
        aiCareerClient = mock(AiCareerClient.class);
        aiGateway = mock(CareerAiGateway.class);
        positionService = new PositionService(positions, companies, applications,
                aiGateway, aiCareerClient, mapper);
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

    @Test
    void analyze成功时落库并返回analysis() {
        Position position = Position.create("p-1", USER_ID, null, "Java 后端", "负责订单系统研发", null);
        when(positions.findByIdAndUserId("p-1", USER_ID)).thenReturn(Optional.of(position));
        when(positions.save(any())).thenAnswer(inv -> inv.getArgument(0));
        JsonNode payload = mapper.createObjectNode().put("positionTitle", "Java 后端");
        when(aiCareerClient.analyzeJd(any())).thenReturn(ApiResponse.ok(payload));
        when(aiGateway.call(eq(USER_ID), isNull(), eq("jd-analysis"), eq("p-1"), eq("rid-1"), eq("JD 分析"),
                any(Supplier.class))).thenAnswer(inv -> {
                    Supplier<JsonNode> aiCall = inv.getArgument(6);
                    return new CareerAiGateway.AiCallResult(true, aiCall.get(), null);
                });

        var result = positionService.analyze(USER_ID, "p-1", "rid-1");

        assertThat(result.get("generated")).isEqualTo(Boolean.TRUE);
        assertThat(result.get("analysis")).isSameAs(payload);
        assertThat(result.get("error")).isNull();
        assertThat(position.getAnalysisJson()).contains("Java 后端");
        verify(positions).save(position);
        ArgumentCaptor<JdAnalysisCommand> captor = ArgumentCaptor.forClass(JdAnalysisCommand.class);
        verify(aiCareerClient).analyzeJd(captor.capture());
        assertThat(captor.getValue().userId()).isEqualTo(USER_ID);
        assertThat(captor.getValue().positionId()).isEqualTo("p-1");
        assertThat(captor.getValue().jdText()).isEqualTo("负责订单系统研发");
        assertThat(captor.getValue().resumeProfile()).isNull();
    }

    @Test
    void analyzeAI失败时不落库并返回error() {
        Position position = Position.create("p-1", USER_ID, null, "Java 后端", "负责订单系统研发", null);
        when(positions.findByIdAndUserId("p-1", USER_ID)).thenReturn(Optional.of(position));
        when(aiGateway.call(eq(USER_ID), isNull(), eq("jd-analysis"), eq("p-1"), eq("rid-2"), eq("JD 分析"),
                any(Supplier.class)))
                .thenReturn(new CareerAiGateway.AiCallResult(false, null, "AI 服务暂不可用，可稍后重试"));

        var result = positionService.analyze(USER_ID, "p-1", "rid-2");

        assertThat(result.get("generated")).isEqualTo(Boolean.FALSE);
        assertThat(result.get("analysis")).isNull();
        assertThat(result.get("error")).isEqualTo("AI 服务暂不可用，可稍后重试");
        assertThat(position.getAnalysisJson()).isNull();
        verify(positions, never()).save(any());
    }

    @Test
    void analyze职位不存在时返回404() {
        when(positions.findByIdAndUserId("p-404", USER_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> positionService.analyze(USER_ID, "p-404", "rid-3"))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(404);
                    assertThat(e.getCode()).isEqualTo("POSITION_NOT_FOUND");
                });
    }
}
