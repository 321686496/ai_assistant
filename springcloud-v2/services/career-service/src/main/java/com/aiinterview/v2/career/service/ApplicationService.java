package com.aiinterview.v2.career.service;

import com.aiinterview.v2.career.client.InterviewLinkClient;
import com.aiinterview.v2.career.dto.ApplicationDtos.ApplicationCommand;
import com.aiinterview.v2.career.dto.ApplicationDtos.ApplicationUpdateCommand;
import com.aiinterview.v2.career.dto.ApplicationDtos.ApplicationView;
import com.aiinterview.v2.career.entity.Application;
import com.aiinterview.v2.career.entity.ApplicationStatus;
import com.aiinterview.v2.career.repository.ApplicationRepository;
import com.aiinterview.v2.career.repository.InterviewRoundRepository;
import com.aiinterview.v2.career.repository.OfferRepository;
import com.aiinterview.v2.common.api.ApiResponse;
import com.aiinterview.v2.common.error.BusinessException;
import feign.FeignException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 申请管道核心：状态机校验、删除级联（软删轮次/Offer + 解除面试关联）。
 * 越权与不存在统一 404 APPLICATION_NOT_FOUND，不暴露资源存在性。
 */
@Service
public class ApplicationService {

    private static final Logger log = LoggerFactory.getLogger(ApplicationService.class);

    private final ApplicationRepository applications;
    private final InterviewRoundRepository rounds;
    private final OfferRepository offers;
    private final CompanyService companyService;
    private final PositionService positionService;
    private final ResumeService resumeService;
    private final InterviewLinkClient interviewLinkClient;

    public ApplicationService(ApplicationRepository applications, InterviewRoundRepository rounds,
                              OfferRepository offers, CompanyService companyService,
                              PositionService positionService, ResumeService resumeService,
                              InterviewLinkClient interviewLinkClient) {
        this.applications = applications;
        this.rounds = rounds;
        this.offers = offers;
        this.companyService = companyService;
        this.positionService = positionService;
        this.resumeService = resumeService;
        this.interviewLinkClient = interviewLinkClient;
    }

    /** 看板列表：按 updatedAt 倒序。 */
    @Transactional(readOnly = true)
    public List<ApplicationView> list(String userId) {
        return applications.findByUserIdAndDeletedFalseOrderByUpdatedAtDesc(userId).stream()
                .map(ApplicationView::of).toList();
    }

    @Transactional(readOnly = true)
    public ApplicationView get(String userId, String applicationId) {
        return ApplicationView.of(requireOwned(userId, applicationId));
    }

    @Transactional
    public ApplicationView create(String userId, ApplicationCommand command) {
        companyService.requireOwned(userId, command.companyId());
        positionService.requireOwned(userId, command.positionId());
        if (isPresent(command.resumeId())) {
            resumeService.requireOwned(userId, command.resumeId());
        }
        ApplicationStatus initial = parseStatus(command.status());
        Application application = Application.create(UUID.randomUUID().toString(), userId,
                command.companyId(), command.positionId(), command.resumeId(),
                command.expectedSalary(), command.notes());
        // 实体出厂即 WISHLIST，只有指定了其它起点状态才需要流转（进入 APPLIED 自动补 appliedAt）
        if (initial != ApplicationStatus.WISHLIST) {
            application.changeStatus(initial);
        }
        return ApplicationView.of(applications.save(application));
    }

    /**
     * 局部更新：状态流转走状态机校验（相同状态为 no-op，不报错也不落库）；
     * 字段为 null 表示不修改。全部为 no-op 时不写库（避免无意义的 updatedAt 抖动）。
     */
    @Transactional
    public ApplicationView update(String userId, String applicationId, ApplicationUpdateCommand command) {
        Application application = requireOwned(userId, applicationId);
        boolean changed = false;
        if (isPresent(command.status())) {
            ApplicationStatus target = parseStatus(command.status());
            if (target != application.getStatus()) {
                if (!application.getStatus().canTransitionTo(target)) {
                    throw BusinessException.conflict("ILLEGAL_TRANSITION",
                            "申请当前状态为 " + application.getStatus() + "，不允许流转到 " + target);
                }
                application.changeStatus(target);
                changed = true;
            }
        }
        if (isPresent(command.resumeId())) {
            resumeService.requireOwned(userId, command.resumeId());
        }
        if (command.resumeId() != null || command.expectedSalary() != null || command.notes() != null) {
            application.update(command.resumeId(), command.expectedSalary(), command.notes());
            changed = true;
        }
        if (changed) {
            applications.save(application);
        }
        return ApplicationView.of(application);
    }

    /**
     * 删除级联：解除面试关联（失败阻止删除，可重试）→ 软删轮次 → 软删 Offer → 软删申请。
     */
    @Transactional
    public void delete(String userId, String applicationId) {
        Application application = requireOwned(userId, applicationId);
        detachInterviews(applicationId);
        rounds.findByApplicationIdAndDeletedFalse(applicationId)
                .forEach(round -> {
                    round.softDelete();
                    rounds.save(round);
                });
        offers.findByApplicationIdAndDeletedFalse(applicationId)
                .forEach(offer -> {
                    offer.softDelete();
                    offers.save(offer);
                });
        application.softDelete();
        applications.save(application);
    }

    /** Task 12 复用：状态联动（accept 置 ACCEPTED）后独立落库，update/delete 已内联 save。 */
    @Transactional
    public Application save(Application application) {
        return applications.save(application);
    }

    /** Task 11/12/13/14 复用：归属校验（他人/已删一律 404）。terminal 状态校验在调用方。 */
    @Transactional(readOnly = true)
    public Application requireOwned(String userId, String applicationId) {
        return applications.findByIdAndUserIdAndDeletedFalse(applicationId, userId)
                .orElseThrow(() -> BusinessException.notFound("APPLICATION_NOT_FOUND", "申请不存在"));
    }

    /** 解除面试关联：远程不可用或返回失败一律 503 并阻止删除（避免残留脏关联）。 */
    private void detachInterviews(String applicationId) {
        ApiResponse<Map<String, Object>> response;
        try {
            response = interviewLinkClient.detachApplication(
                    new InterviewLinkClient.DetachCommand(applicationId));
        } catch (FeignException e) {
            log.warn("解除面试关联调用失败 applicationId={}: {}", applicationId, e.getMessage());
            throw new BusinessException(503, "INTERVIEW_SERVICE_UNAVAILABLE", "面试服务暂不可用，请稍后重试");
        }
        if (response == null || !response.success()) {
            log.warn("解除面试关联返回失败 applicationId={}", applicationId);
            throw new BusinessException(503, "INTERVIEW_SERVICE_UNAVAILABLE", "面试服务暂不可用，请稍后重试");
        }
    }

    private ApplicationStatus parseStatus(String status) {
        if (!isPresent(status)) {
            return ApplicationStatus.WISHLIST;
        }
        try {
            return ApplicationStatus.valueOf(status.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw BusinessException.badRequest("INVALID_STATUS", "非法的申请状态：" + status);
        }
    }

    private static boolean isPresent(String value) {
        return value != null && !value.isBlank();
    }
}
