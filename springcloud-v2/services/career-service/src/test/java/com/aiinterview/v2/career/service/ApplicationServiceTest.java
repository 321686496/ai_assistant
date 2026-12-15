package com.aiinterview.v2.career.service;

import com.aiinterview.v2.career.client.InterviewLinkClient;
import com.aiinterview.v2.career.dto.ApplicationDtos.ApplicationCommand;
import com.aiinterview.v2.career.dto.ApplicationDtos.ApplicationUpdateCommand;
import com.aiinterview.v2.career.dto.ApplicationDtos.ApplicationView;
import com.aiinterview.v2.career.entity.Application;
import com.aiinterview.v2.career.entity.ApplicationStatus;
import com.aiinterview.v2.career.entity.Offer;
import com.aiinterview.v2.career.entity.Resume;
import com.aiinterview.v2.career.repository.ApplicationRepository;
import com.aiinterview.v2.career.repository.InterviewRoundRepository;
import com.aiinterview.v2.career.repository.OfferRepository;
import com.aiinterview.v2.common.api.ApiError;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.error.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ApplicationServiceTest {

    private static final String USER_ID = "u-1";

    private ApplicationRepository applications;
    private InterviewRoundRepository rounds;
    private OfferRepository offers;
    private CompanyService companyService;
    private PositionService positionService;
    private ResumeService resumeService;
    private InterviewLinkClient interviewLinkClient;
    private ApplicationService applicationService;

    @BeforeEach
    void setUp() {
        applications = mock(ApplicationRepository.class);
        rounds = mock(InterviewRoundRepository.class);
        offers = mock(OfferRepository.class);
        companyService = mock(CompanyService.class);
        positionService = mock(PositionService.class);
        resumeService = mock(ResumeService.class);
        interviewLinkClient = mock(InterviewLinkClient.class);
        applicationService = new ApplicationService(applications, rounds, offers,
                companyService, positionService, resumeService, interviewLinkClient);
        // 引用校验默认放行（requireOwned 返回任意对象即可）
        when(companyService.requireOwned(anyString(), anyString())).thenReturn(null);
        when(positionService.requireOwned(anyString(), anyString())).thenReturn(null);
        when(resumeService.requireOwned(anyString(), anyString())).thenReturn(
                Resume.processing("r-1", USER_ID, 1, "resume.pdf", "pdf"));
    }

    @Test
    void 创建申请默认WISHLIST() {
        when(applications.save(any())).thenAnswer(inv -> inv.getArgument(0));

        ApplicationView view = applicationService.create(USER_ID, new ApplicationCommand(
                "c-1", "p-1", "r-1", "30k", "目标公司", null));

        assertThat(view.status()).isEqualTo("WISHLIST");
    }

    @Test
    void 创建即指定状态需合法起点() {
        when(applications.save(any())).thenAnswer(inv -> inv.getArgument(0));
        ApplicationView view = applicationService.create(USER_ID, new ApplicationCommand(
                "c-1", "p-1", null, null, null, "INTERVIEWING"));
        assertThat(view.status()).isEqualTo("INTERVIEWING");
    }

    @Test
    void 非法状态流转返回409带当前状态() {
        Application application = Application.create("a-1", USER_ID, "c-1", "p-1", null, null, null);
        application.changeStatus(ApplicationStatus.APPLIED);
        application.changeStatus(ApplicationStatus.INTERVIEWING);
        when(applications.findByIdAndUserIdAndDeletedFalse("a-1", USER_ID))
                .thenReturn(Optional.of(application));

        assertThatThrownBy(() -> applicationService.update(USER_ID, "a-1",
                new ApplicationUpdateCommand("WISHLIST", null, null, null)))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(409);
                    assertThat(e.getCode()).isEqualTo("ILLEGAL_TRANSITION");
                    assertThat(e.getMessage()).contains("INTERVIEWING");
                });
        verify(applications, never()).save(any());
    }

    @Test
    void terminal状态不可再流转() {
        Application application = Application.create("a-1", USER_ID, "c-1", "p-1", null, null, null);
        application.changeStatus(ApplicationStatus.ACCEPTED);
        when(applications.findByIdAndUserIdAndDeletedFalse("a-1", USER_ID))
                .thenReturn(Optional.of(application));

        assertThatThrownBy(() -> applicationService.update(USER_ID, "a-1",
                new ApplicationUpdateCommand("INTERVIEWING", null, null, null)))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(409);
                    assertThat(e.getCode()).isEqualTo("ILLEGAL_TRANSITION");
                    assertThat(e.getMessage()).contains("ACCEPTED");
                });
    }

    @Test
    void 相同状态为noop不报错() {
        Application application = Application.create("a-1", USER_ID, "c-1", "p-1", null, null, null);
        when(applications.findByIdAndUserIdAndDeletedFalse("a-1", USER_ID))
                .thenReturn(Optional.of(application));

        ApplicationView view = applicationService.update(USER_ID, "a-1",
                new ApplicationUpdateCommand("WISHLIST", null, null, null));

        assertThat(view.status()).isEqualTo("WISHLIST");
        verify(applications, never()).save(any());
    }

    @Test
    void 流转到APPLIED自动补appliedAt() {
        Application application = Application.create("a-1", USER_ID, "c-1", "p-1", null, null, null);
        when(applications.findByIdAndUserIdAndDeletedFalse("a-1", USER_ID))
                .thenReturn(Optional.of(application));

        ApplicationView view = applicationService.update(USER_ID, "a-1",
                new ApplicationUpdateCommand("applied", null, null, null));

        assertThat(view.status()).isEqualTo("APPLIED");
        assertThat(view.appliedAt()).isNotNull();
    }

    @Test
    void 非法状态字符串返回400() {
        Application application = Application.create("a-1", USER_ID, "c-1", "p-1", null, null, null);
        when(applications.findByIdAndUserIdAndDeletedFalse("a-1", USER_ID))
                .thenReturn(Optional.of(application));

        assertThatThrownBy(() -> applicationService.update(USER_ID, "a-1",
                new ApplicationUpdateCommand("HIRING", null, null, null)))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(400);
                    assertThat(e.getCode()).isEqualTo("INVALID_STATUS");
                });
    }

    @Test
    void 越权或不存在申请返回404() {
        when(applications.findByIdAndUserIdAndDeletedFalse("a-9", USER_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> applicationService.get(USER_ID, "a-9"))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(404);
                    assertThat(e.getCode()).isEqualTo("APPLICATION_NOT_FOUND");
                });
    }

    @Test
    void 删除级联软删轮次与offer并解除面试关联() {
        Application application = Application.create("a-1", USER_ID, "c-1", "p-1", null, null, null);
        when(applications.findByIdAndUserIdAndDeletedFalse("a-1", USER_ID))
                .thenReturn(Optional.of(application));
        when(rounds.findByApplicationIdAndDeletedFalse("a-1")).thenReturn(List.of());
        when(offers.findByApplicationIdAndDeletedFalse("a-1")).thenReturn(List.of(Offer.create(
                "o-1", "a-1", "30k", null, null, null, null, null, null)));
        when(interviewLinkClient.detachApplication(any()))
                .thenReturn(ApiResponse.ok(Map.of("detached", 2)));

        applicationService.delete(USER_ID, "a-1");

        verify(interviewLinkClient).detachApplication(
                new InterviewLinkClient.DetachCommand("a-1"));
        ArgumentCaptor<Offer> offerCaptor = ArgumentCaptor.forClass(Offer.class);
        verify(offers).save(offerCaptor.capture());
        assertThat(offerCaptor.getValue().isDeleted()).isTrue();
        ArgumentCaptor<Application> appCaptor = ArgumentCaptor.forClass(Application.class);
        verify(applications).save(appCaptor.capture());
        assertThat(appCaptor.getValue().isDeleted()).isTrue();
        assertThat(application.getStatus()).isEqualTo(ApplicationStatus.WISHLIST);
    }

    @Test
    void 解除面试关联失败时删除被阻止() {
        Application application = Application.create("a-1", USER_ID, "c-1", "p-1", null, null, null);
        when(applications.findByIdAndUserIdAndDeletedFalse("a-1", USER_ID))
                .thenReturn(Optional.of(application));
        when(interviewLinkClient.detachApplication(any()))
                .thenThrow(new BusinessException(503, "INTERVIEW_SERVICE_UNAVAILABLE", "面试服务暂不可用"));

        assertThatThrownBy(() -> applicationService.delete(USER_ID, "a-1"))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(503);
                    assertThat(e.getCode()).isEqualTo("INTERVIEW_SERVICE_UNAVAILABLE");
                });
        verify(applications, never()).save(any());
    }

    @Test
    void 解除面试关联返回失败体同样阻止删除() {
        Application application = Application.create("a-1", USER_ID, "c-1", "p-1", null, null, null);
        when(applications.findByIdAndUserIdAndDeletedFalse("a-1", USER_ID))
                .thenReturn(Optional.of(application));
        when(interviewLinkClient.detachApplication(any()))
                .thenReturn(new ApiResponse<>(false, null,
                        new ApiError("BOOM", "内部错误")));

        assertThatThrownBy(() -> applicationService.delete(USER_ID, "a-1"))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(503);
                    assertThat(e.getCode()).isEqualTo("INTERVIEW_SERVICE_UNAVAILABLE");
                });
        verify(applications, never()).save(any());
        verify(offers, never()).save(any());
    }

    @Test
    void 更新时引用他人简历按404处理() {
        Application application = Application.create("a-1", USER_ID, "c-1", "p-1", null, null, null);
        when(applications.findByIdAndUserIdAndDeletedFalse("a-1", USER_ID))
                .thenReturn(Optional.of(application));
        when(resumeService.requireOwned(USER_ID, "r-9")).thenThrow(
                BusinessException.notFound("RESUME_NOT_FOUND", "简历不存在"));

        assertThatThrownBy(() -> applicationService.update(USER_ID, "a-1",
                new ApplicationUpdateCommand(null, "r-9", null, null)))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(404);
                    assertThat(e.getCode()).isEqualTo("RESUME_NOT_FOUND");
                });
    }

    @Test
    void 列表按更新时间倒序返回视图() {
        Application application = Application.create("a-1", USER_ID, "c-1", "p-1", null, null, "备注");
        when(applications.findByUserIdAndDeletedFalseOrderByUpdatedAtDesc(USER_ID))
                .thenReturn(List.of(application));

        List<ApplicationView> views = applicationService.list(USER_ID);

        assertThat(views).hasSize(1);
        assertThat(views.get(0).id()).isEqualTo("a-1");
        assertThat(views.get(0).notes()).isEqualTo("备注");
    }
}
