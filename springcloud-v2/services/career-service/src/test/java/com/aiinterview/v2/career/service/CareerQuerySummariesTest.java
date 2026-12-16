package com.aiinterview.v2.career.service;

import com.aiinterview.v2.career.entity.Application;
import com.aiinterview.v2.career.entity.ApplicationStatus;
import com.aiinterview.v2.career.entity.Company;
import com.aiinterview.v2.career.entity.InterviewRound;
import com.aiinterview.v2.career.entity.Position;
import com.aiinterview.v2.career.entity.RoundStatus;
import com.aiinterview.v2.career.repository.ApplicationRepository;
import com.aiinterview.v2.career.repository.CompanyRepository;
import com.aiinterview.v2.career.repository.InterviewRoundRepository;
import com.aiinterview.v2.career.repository.OfferRepository;
import com.aiinterview.v2.career.repository.PositionRepository;
import com.aiinterview.v2.career.repository.ResumeRepository;
import com.aiinterview.v2.common.feign.client.CareerInternalClient.CareerApplicationSummaryPayload;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 申请摘要映射：智能体「我的申请进展」工具（get_application_status 不传 id 分支）的数据出口。
 * 键名与顺序必须与 common-feign 的 CareerApplicationSummaryPayload 记录组件逐字一致，
 * 否则 Feign 端反序列化会静默丢字段（计划④ Produces 第 6 节合同）。
 */
class CareerQuerySummariesTest {

    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
    private final ApplicationRepository applications = mock(ApplicationRepository.class);
    private final CompanyRepository companies = mock(CompanyRepository.class);
    private final PositionRepository positions = mock(PositionRepository.class);
    private final ResumeRepository resumes = mock(ResumeRepository.class);
    private final InterviewRoundRepository rounds = mock(InterviewRoundRepository.class);
    private final OfferRepository offers = mock(OfferRepository.class);
    private final CareerQueryService service = new CareerQueryService(
            mock(PositionService.class), mock(ResumeService.class), mock(ApplicationService.class),
            applications, companies, positions, resumes, rounds, offers, mapper);

    private Application application(String id, String status, String companyId, Instant updatedAt) {
        Application application = Mockito.mock(Application.class);
        when(application.getId()).thenReturn(id);
        when(application.getStatus()).thenReturn(ApplicationStatus.valueOf(status));
        when(application.getCompanyId()).thenReturn(companyId);
        when(application.getPositionId()).thenReturn("pos-1");
        when(application.getUpdatedAt()).thenReturn(updatedAt);
        return application;
    }

    @Test
    void 摘要聚合公司职位与下一轮信息() {
        // 必须先构造好 mock 申请再喂给仓储打桩：内联在 thenReturn 参数里会与外层
        // 进行中的 stubbing 冲突（UnfinishedStubbing）
        Application first = application("app-1", "INTERVIEWING", "c-1", Instant.parse("2026-12-14T00:00:00Z"));
        when(applications.findByUserIdAndDeletedFalseOrderByUpdatedAtDesc("u-1")).thenReturn(List.of(first));
        Company company = Mockito.mock(Company.class);
        when(company.getName()).thenReturn("字节跳动");
        when(companies.findById("c-1")).thenReturn(Optional.of(company));
        Position position = Mockito.mock(Position.class);
        when(position.getTitle()).thenReturn("Java 后端");
        when(positions.findById("pos-1")).thenReturn(Optional.of(position));
        InterviewRound planned = Mockito.mock(InterviewRound.class);
        when(planned.getStatus()).thenReturn(RoundStatus.PLANNED);
        when(planned.getRoundType()).thenReturn("TECH1");
        when(planned.getScheduledAt()).thenReturn(Instant.parse("2026-12-20T14:00:00Z"));
        InterviewRound done = Mockito.mock(InterviewRound.class);
        when(done.getStatus()).thenReturn(RoundStatus.COMPLETED);
        when(rounds.findByApplicationIdAndDeletedFalseOrderByScheduledAtAsc("app-1"))
                .thenReturn(List.of(done, planned));

        List<Map<String, Object>> summaries = service.applicationSummaries("u-1");

        assertThat(summaries).hasSize(1);
        Map<String, Object> summary = summaries.get(0);
        // 键顺序即合同顺序（LinkedHashMap 落库后按此序列化）
        assertThat(summary.keySet()).containsExactly("id", "status", "companyName", "positionTitle",
                "updatedAt", "roundCount", "nextRoundType", "nextRoundScheduledAt");
        assertThat(summary.get("id")).isEqualTo("app-1");
        assertThat(summary.get("status")).isEqualTo("INTERVIEWING");
        assertThat(summary.get("companyName")).isEqualTo("字节跳动");
        assertThat(summary.get("positionTitle")).isEqualTo("Java 后端");
        assertThat(summary.get("updatedAt")).isEqualTo(Instant.parse("2026-12-14T00:00:00Z"));
        assertThat(summary.get("roundCount")).isEqualTo(2);
        assertThat(summary.get("nextRoundType")).isEqualTo("TECH1");
        assertThat(summary.get("nextRoundScheduledAt")).isEqualTo(Instant.parse("2026-12-20T14:00:00Z"));

        CareerApplicationSummaryPayload view =
                mapper.convertValue(summary, CareerApplicationSummaryPayload.class);
        assertThat(view.id()).isEqualTo("app-1");
        assertThat(view.status()).isEqualTo("INTERVIEWING");
        assertThat(view.companyName()).isEqualTo("字节跳动");
        assertThat(view.positionTitle()).isEqualTo("Java 后端");
        assertThat(view.updatedAt()).isEqualTo(Instant.parse("2026-12-14T00:00:00Z"));
        assertThat(view.roundCount()).isEqualTo(2);
        assertThat(view.nextRoundType()).isEqualTo("TECH1");
        assertThat(view.nextRoundScheduledAt()).isEqualTo(Instant.parse("2026-12-20T14:00:00Z"));
    }

    @Test
    void 公司缺失与无待办轮次时字段为null() {
        Application second = application("app-2", "WISHLIST", null, Instant.parse("2026-12-13T00:00:00Z"));
        when(applications.findByUserIdAndDeletedFalseOrderByUpdatedAtDesc("u-1")).thenReturn(List.of(second));
        when(positions.findById("pos-1")).thenReturn(Optional.empty());
        when(rounds.findByApplicationIdAndDeletedFalseOrderByScheduledAtAsc("app-2")).thenReturn(List.of());

        List<Map<String, Object>> summaries = service.applicationSummaries("u-1");

        Map<String, Object> summary = summaries.get(0);
        assertThat(summary.get("companyName")).isNull();
        assertThat(summary.get("positionTitle")).isNull();
        assertThat(summary.get("roundCount")).isEqualTo(0);
        assertThat(summary.get("nextRoundType")).isNull();
        assertThat(summary.get("nextRoundScheduledAt")).isNull();
        // 可空字段仍参与反序列化：记录组件保持 null 而非缺键报错
        CareerApplicationSummaryPayload view =
                mapper.convertValue(summary, CareerApplicationSummaryPayload.class);
        assertThat(view.companyName()).isNull();
        assertThat(view.roundCount()).isZero();
    }
}
