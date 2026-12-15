package com.aiinterview.v2.user.service;

import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.common.quota.QuotaKeys;
import com.aiinterview.v2.user.dto.AiDebitRequest;
import com.aiinterview.v2.user.dto.AiQuotaView;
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
    void 正常扣减1次credit并记录流水() {
        UserProfile profile = UserProfile.create(USER_ID, "a@b.c", "张三", false, 30, 5);
        when(profiles.findForUpdate(USER_ID)).thenReturn(Optional.of(profile));
        when(operations.findById("op-1")).thenReturn(Optional.empty());

        AiQuotaView view = quotaService.aiDebit(USER_ID,
                new AiDebitRequest("op-1", QuotaKeys.RESUME_PARSE, "上传简历"));

        assertThat(view.credits()).isEqualTo(4);
        assertThat(view.quotaKey()).isEqualTo(QuotaKeys.RESUME_PARSE);
        ArgumentCaptor<QuotaOperation> opCaptor = ArgumentCaptor.forClass(QuotaOperation.class);
        verify(operations).save(opCaptor.capture());
        assertThat(opCaptor.getValue().getKind()).isEqualTo("AI_DEBIT");
        ArgumentCaptor<UsageLog> logCaptor = ArgumentCaptor.forClass(UsageLog.class);
        verify(usageLogs).save(logCaptor.capture());
        assertThat(logCaptor.getValue().getRefId()).isEqualTo(QuotaKeys.RESUME_PARSE);
    }

    @Test
    void 相同operationId幂等返回首次结果() {
        UserProfile profile = UserProfile.create(USER_ID, "a@b.c", "张三", false, 30, 5);
        when(profiles.findForUpdate(USER_ID)).thenReturn(Optional.of(profile));
        when(operations.findById("op-1")).thenReturn(Optional.of(new QuotaOperation("op-1", USER_ID,
                "AI_DEBIT", 0, 1, 30, 4)));

        AiQuotaView view = quotaService.aiDebit(USER_ID,
                new AiDebitRequest("op-1", QuotaKeys.OFFER_COMPARE, "对比"));

        assertThat(view.credits()).isEqualTo(4);
        verify(operations, never()).save(any());
        verify(usageLogs, never()).save(any());
    }

    @Test
    void credit不足返回402() {
        UserProfile profile = UserProfile.create(USER_ID, "a@b.c", "张三", false, 30, 0);
        when(profiles.findForUpdate(USER_ID)).thenReturn(Optional.of(profile));
        when(operations.findById("op-1")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> quotaService.aiDebit(USER_ID,
                new AiDebitRequest("op-1", QuotaKeys.ONBOARDING_PLAN, "生成计划")))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(402);
                    assertThat(e.getCode()).isEqualTo("INSUFFICIENT_QUOTA");
                });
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
    void 退款归还1次credit且记录AI_REFUND流水() {
        UserProfile profile = UserProfile.create(USER_ID, "a@b.c", "张三", false, 30, 4);
        when(profiles.findForUpdate(USER_ID)).thenReturn(Optional.of(profile));
        when(operations.findById("op-1:refund")).thenReturn(Optional.empty());

        AiQuotaView view = quotaService.aiRefund(USER_ID,
                new AiDebitRequest("op-1:refund", QuotaKeys.OFFER_COMPARE, "AI 失败退款"));

        assertThat(view.credits()).isEqualTo(5);
        ArgumentCaptor<QuotaOperation> opCaptor = ArgumentCaptor.forClass(QuotaOperation.class);
        verify(operations).save(opCaptor.capture());
        assertThat(opCaptor.getValue().getKind()).isEqualTo("AI_REFUND");
    }

    @Test
    void 相同退款operationId幂等() {
        UserProfile profile = UserProfile.create(USER_ID, "a@b.c", "张三", false, 30, 5);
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
}
