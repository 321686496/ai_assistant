package com.aiinterview.v2.user.service;

import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.common.quota.QuotaKeys;
import com.aiinterview.v2.user.dto.AdminUpdateRequest;
import com.aiinterview.v2.user.dto.AiDebitRequest;
import com.aiinterview.v2.user.dto.AiQuotaView;
import com.aiinterview.v2.user.dto.GrantRequest;
import com.aiinterview.v2.user.dto.ProfileView;
import com.aiinterview.v2.user.dto.ProfileSyncRequest;
import com.aiinterview.v2.user.entity.QuotaOperation;
import com.aiinterview.v2.user.entity.UsageLog;
import com.aiinterview.v2.user.entity.UserProfile;
import com.aiinterview.v2.user.repository.QuotaOperationRepository;
import com.aiinterview.v2.user.repository.UsageLogRepository;
import com.aiinterview.v2.user.repository.UserProfileRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class QuotaServiceAiDebitTest {

    private static final String USER_ID = "user-1";

    private UserProfileRepository profiles;
    private QuotaOperationRepository operations;
    private UsageLogRepository usageLogs;
    private QuotaService quotaService;

    @BeforeEach
    void setUp() {
        profiles = mock(UserProfileRepository.class);
        operations = mock(QuotaOperationRepository.class);
        usageLogs = mock(UsageLogRepository.class);
        quotaService = new QuotaService(profiles, operations, usageLogs);
    }

    @Test
    void 简历解析扣减独立池且不影响复盘次数() {
        UserProfile profile = UserProfile.create(USER_ID, "a@b.c", "张三", false, 30, 5, 3);
        when(profiles.findForUpdate(USER_ID)).thenReturn(Optional.of(profile));
        when(operations.findById("op-1")).thenReturn(Optional.empty());

        AiQuotaView view = quotaService.aiDebit(USER_ID,
                new AiDebitRequest("op-1", QuotaKeys.RESUME_PARSE, "上传简历"));

        assertThat(view.credits()).isEqualTo(2);
        assertThat(view.quotaKey()).isEqualTo(QuotaKeys.RESUME_PARSE);
        assertThat(profile.getResumeParseCredits()).isEqualTo(2);
        assertThat(profile.getReportCredits()).isEqualTo(5);
        assertThat(profile.getQuotaMinutes()).isEqualTo(30);
        ArgumentCaptor<QuotaOperation> opCaptor = ArgumentCaptor.forClass(QuotaOperation.class);
        verify(operations).save(opCaptor.capture());
        assertThat(opCaptor.getValue().getKind()).isEqualTo("AI_DEBIT");
        ArgumentCaptor<UsageLog> logCaptor = ArgumentCaptor.forClass(UsageLog.class);
        verify(usageLogs).save(logCaptor.capture());
        UsageLog log = logCaptor.getValue();
        assertThat(log.getRefId()).isEqualTo(QuotaKeys.RESUME_PARSE);
        assertThat(log.getResumeCredits()).isEqualTo(1);
        assertThat(log.getCredits()).isZero();
        assertThat(log.getBalanceCredits()).isEqualTo(5);
        assertThat(log.getBalanceResumeCredits()).isEqualTo(2);
    }

    @Test
    void 其他AI动作仍扣减复盘次数且不动简历解析次数() {
        UserProfile profile = UserProfile.create(USER_ID, "a@b.c", "张三", false, 30, 5, 3);
        when(profiles.findForUpdate(USER_ID)).thenReturn(Optional.of(profile));
        when(operations.findById("op-1")).thenReturn(Optional.empty());

        AiQuotaView view = quotaService.aiDebit(USER_ID,
                new AiDebitRequest("op-1", QuotaKeys.OFFER_COMPARE, "对比 Offer"));

        assertThat(view.credits()).isEqualTo(4);
        assertThat(profile.getReportCredits()).isEqualTo(4);
        assertThat(profile.getResumeParseCredits()).isEqualTo(3);
        ArgumentCaptor<UsageLog> logCaptor = ArgumentCaptor.forClass(UsageLog.class);
        verify(usageLogs).save(logCaptor.capture());
        assertThat(logCaptor.getValue().getCredits()).isEqualTo(1);
        assertThat(logCaptor.getValue().getResumeCredits()).isZero();
        assertThat(logCaptor.getValue().getBalanceResumeCredits()).isEqualTo(3);
    }

    @Test
    void 简历解析次数不足时即使复盘次数充足也返回402() {
        UserProfile profile = UserProfile.create(USER_ID, "a@b.c", "张三", false, 30, 5, 0);
        when(profiles.findForUpdate(USER_ID)).thenReturn(Optional.of(profile));
        when(operations.findById("op-1")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> quotaService.aiDebit(USER_ID,
                new AiDebitRequest("op-1", QuotaKeys.RESUME_PARSE, "上传简历")))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(402);
                    assertThat(e.getCode()).isEqualTo("INSUFFICIENT_QUOTA");
                    assertThat(e.getMessage()).contains("简历解析次数不足");
                });
        assertThat(profile.getReportCredits()).isEqualTo(5);
        verify(operations, never()).save(any());
    }

    @Test
    void 复盘次数不足时即使简历解析次数充足也返回402() {
        UserProfile profile = UserProfile.create(USER_ID, "a@b.c", "张三", false, 30, 0, 3);
        when(profiles.findForUpdate(USER_ID)).thenReturn(Optional.of(profile));
        when(operations.findById("op-1")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> quotaService.aiDebit(USER_ID,
                new AiDebitRequest("op-1", QuotaKeys.ONBOARDING_PLAN, "生成计划")))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(402);
                    assertThat(e.getCode()).isEqualTo("INSUFFICIENT_QUOTA");
                });
        assertThat(profile.getResumeParseCredits()).isEqualTo(3);
    }

    @Test
    void 相同operationId幂等返回首次结果() {
        UserProfile profile = UserProfile.create(USER_ID, "a@b.c", "张三", false, 30, 5, 3);
        when(profiles.findForUpdate(USER_ID)).thenReturn(Optional.of(profile));
        when(operations.findById("op-1")).thenReturn(Optional.of(new QuotaOperation("op-1", USER_ID,
                "AI_DEBIT", 0, 1, 30, 4)));

        AiQuotaView view = quotaService.aiDebit(USER_ID,
                new AiDebitRequest("op-1", QuotaKeys.OFFER_COMPARE, "对比"));

        assertThat(view.credits()).isEqualTo(4);
        assertThat(profile.getReportCredits()).isEqualTo(5);
        verify(operations, never()).save(any());
        verify(usageLogs, never()).save(any());
    }

    @Test
    void 未知quotaKey返回400() {
        assertThatThrownBy(() -> quotaService.aiDebit(USER_ID,
                new AiDebitRequest("op-1", "unknownKey", "备注")))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(400);
                    assertThat(e.getCode()).isEqualTo("UNKNOWN_QUOTA_KEY");
                });
        verify(profiles, never()).findForUpdate(any());
    }

    @Test
    void 简历解析退款归还简历池且记录AI_REFUND流水() {
        UserProfile profile = UserProfile.create(USER_ID, "a@b.c", "张三", false, 30, 5, 2);
        when(profiles.findForUpdate(USER_ID)).thenReturn(Optional.of(profile));
        when(operations.findById("op-1:refund")).thenReturn(Optional.empty());

        AiQuotaView view = quotaService.aiRefund(USER_ID,
                new AiDebitRequest("op-1:refund", QuotaKeys.RESUME_PARSE, "简历解析失败退款"));

        assertThat(view.credits()).isEqualTo(3);
        assertThat(profile.getResumeParseCredits()).isEqualTo(3);
        assertThat(profile.getReportCredits()).isEqualTo(5);
        ArgumentCaptor<QuotaOperation> opCaptor = ArgumentCaptor.forClass(QuotaOperation.class);
        verify(operations).save(opCaptor.capture());
        assertThat(opCaptor.getValue().getKind()).isEqualTo("AI_REFUND");
        ArgumentCaptor<UsageLog> logCaptor = ArgumentCaptor.forClass(UsageLog.class);
        verify(usageLogs).save(logCaptor.capture());
        assertThat(logCaptor.getValue().getKind()).isEqualTo("AI_REFUND");
        assertThat(logCaptor.getValue().getResumeCredits()).isEqualTo(1);
        assertThat(logCaptor.getValue().getCredits()).isZero();
    }

    @Test
    void 其他AI动作退款归还复盘次数() {
        UserProfile profile = UserProfile.create(USER_ID, "a@b.c", "张三", false, 30, 4, 3);
        when(profiles.findForUpdate(USER_ID)).thenReturn(Optional.of(profile));
        when(operations.findById("op-1:refund")).thenReturn(Optional.empty());

        AiQuotaView view = quotaService.aiRefund(USER_ID,
                new AiDebitRequest("op-1:refund", QuotaKeys.OFFER_COMPARE, "AI 失败退款"));

        assertThat(view.credits()).isEqualTo(5);
        assertThat(profile.getReportCredits()).isEqualTo(5);
        assertThat(profile.getResumeParseCredits()).isEqualTo(3);
        ArgumentCaptor<UsageLog> logCaptor = ArgumentCaptor.forClass(UsageLog.class);
        verify(usageLogs).save(logCaptor.capture());
        assertThat(logCaptor.getValue().getCredits()).isEqualTo(1);
        assertThat(logCaptor.getValue().getResumeCredits()).isZero();
    }

    @Test
    void 相同退款operationId幂等() {
        UserProfile profile = UserProfile.create(USER_ID, "a@b.c", "张三", false, 30, 5, 3);
        when(profiles.findForUpdate(USER_ID)).thenReturn(Optional.of(profile));
        when(operations.findById("op-1:refund")).thenReturn(Optional.of(new QuotaOperation(
                "op-1:refund", USER_ID, "AI_REFUND", 0, 1, 30, 5)));

        quotaService.aiRefund(USER_ID, new AiDebitRequest("op-1:refund", QuotaKeys.RESUME_PARSE, "重试退款"));

        verify(operations, never()).save(any());
        verify(usageLogs, never()).save(any());
    }

    @Test
    void 调用量统计按quotaKey聚合() {
        when(usageLogs.countGroupedByRefId("AI_DEBIT")).thenReturn(List.of(
                new Object[]{"resumeParse", 3L},
                new Object[]{"offerCompare", 1L}));

        Map<String, Long> stats = quotaService.aiUsageStats();

        assertThat(stats).containsEntry("resumeParse", 3L).containsEntry("offerCompare", 1L);
    }

    @Test
    void 套餐发放同时增加三个余额池并记录权益获取流水() {
        UserProfile profile = UserProfile.create(USER_ID, "a@b.c", "张三", false, 0, 0, 0);
        when(profiles.findForUpdate(USER_ID)).thenReturn(Optional.of(profile));
        when(operations.findById("grant:o1")).thenReturn(Optional.empty());

        ProfileView view = quotaService.grant(new GrantRequest(USER_ID, "pro", 30, 600, 30, 30, "o1"));

        assertThat(view.quotaMinutes()).isEqualTo(600);
        assertThat(view.reportCredits()).isEqualTo(30);
        assertThat(view.resumeParseCredits()).isEqualTo(30);
        assertThat(view.plan()).isEqualTo("pro");
        assertThat(view.planExpiresAt()).isNotNull();
        ArgumentCaptor<UsageLog> logCaptor = ArgumentCaptor.forClass(UsageLog.class);
        verify(usageLogs).save(logCaptor.capture());
        UsageLog log = logCaptor.getValue();
        assertThat(log.getKind()).isEqualTo("GRANT");
        assertThat(log.getMinutes()).isEqualTo(600);
        assertThat(log.getCredits()).isEqualTo(30);
        assertThat(log.getResumeCredits()).isEqualTo(30);
        assertThat(log.getBalanceResumeCredits()).isEqualTo(30);
        assertThat(log.getRefId()).isEqualTo("o1");
    }

    @Test
    void 管理员调整权益时记录带符号的ADMIN_ADJUST流水() {
        UserProfile profile = UserProfile.create(USER_ID, "a@b.c", "张三", false, 30, 3, 3);
        when(profiles.findForUpdate(USER_ID)).thenReturn(Optional.of(profile));

        ProfileView view = quotaService.adminUpdate(USER_ID,
                new AdminUpdateRequest(null, null, null, 5, 2, null));

        assertThat(view.reportCredits()).isEqualTo(5);
        assertThat(view.resumeParseCredits()).isEqualTo(2);
        ArgumentCaptor<UsageLog> logCaptor = ArgumentCaptor.forClass(UsageLog.class);
        verify(usageLogs).save(logCaptor.capture());
        UsageLog log = logCaptor.getValue();
        assertThat(log.getKind()).isEqualTo("ADMIN_ADJUST");
        assertThat(log.getCredits()).isEqualTo(2);
        assertThat(log.getResumeCredits()).isEqualTo(-1);
        assertThat(log.getBalanceCredits()).isEqualTo(5);
        assertThat(log.getBalanceResumeCredits()).isEqualTo(2);
    }

    @Test
    void 新用户初始化三个余额池且简历解析默认3次() {
        UserProfile created = UserProfile.create("new-user", "a@b.c", "新用户", false,
                QuotaService.FREE_MINUTES, QuotaService.FREE_CREDITS, QuotaService.FREE_RESUME_CREDITS);
        when(profiles.findById("new-user")).thenReturn(Optional.of(created));

        ProfileView view = quotaService.sync(new ProfileSyncRequest("new-user", "a@b.c", "新用户", "USER"));

        verify(profiles).upsert("new-user", "a@b.c", "新用户", false,
                QuotaService.FREE_MINUTES, QuotaService.FREE_CREDITS, QuotaService.FREE_RESUME_CREDITS);
        assertThat(view.quotaMinutes()).isEqualTo(QuotaService.FREE_MINUTES);
        assertThat(view.reportCredits()).isEqualTo(QuotaService.FREE_CREDITS);
        assertThat(view.resumeParseCredits()).isEqualTo(QuotaService.FREE_RESUME_CREDITS);
    }
}
