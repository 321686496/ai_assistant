package com.aiinterview.v2.user.service;

import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.common.quota.QuotaKeys;
import com.aiinterview.v2.user.dto.AdminUpdateRequest;
import com.aiinterview.v2.user.dto.AiDebitRequest;
import com.aiinterview.v2.user.dto.AiQuotaView;
import com.aiinterview.v2.user.dto.DebitRequest;
import com.aiinterview.v2.user.dto.GrantRequest;
import com.aiinterview.v2.user.dto.PageView;
import com.aiinterview.v2.user.dto.ProfileSyncRequest;
import com.aiinterview.v2.user.dto.ProfileView;
import com.aiinterview.v2.user.dto.QuotaView;
import com.aiinterview.v2.user.dto.UsageLogView;
import com.aiinterview.v2.user.entity.QuotaOperation;
import com.aiinterview.v2.user.entity.UsageLog;
import com.aiinterview.v2.user.entity.UserProfile;
import com.aiinterview.v2.user.repository.QuotaOperationRepository;
import com.aiinterview.v2.user.repository.UsageLogRepository;
import com.aiinterview.v2.user.repository.UserProfileRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 额度账户的唯一数据源：注册建档、扣减、退款、套餐发放全部在这里完成。
 * 扣减使用行级锁 + 幂等表，保证并发与重试都不会重复扣费。
 * 余额池：quotaMinutes（面试时长）、reportCredits（复盘及其他 AI 动作）、
 * resumeParseCredits（简历解析，独立于复盘次数）。
 */
@Service
public class QuotaService {

    public static final int FREE_MINUTES = 30;
    public static final int FREE_CREDITS = 3;
    /** 免费版赠送的简历解析次数，与复盘次数独立。 */
    public static final int FREE_RESUME_CREDITS = 3;

    /** 每次 AI 动作固定扣减的 credit 数。 */
    public static final int AI_ACTION_CREDIT = 1;

    private final UserProfileRepository profiles;
    private final QuotaOperationRepository operations;
    private final UsageLogRepository usageLogs;

    public QuotaService(UserProfileRepository profiles, QuotaOperationRepository operations,
                        UsageLogRepository usageLogs) {
        this.profiles = profiles;
        this.operations = operations;
        this.usageLogs = usageLogs;
    }

    @Transactional
    public ProfileView sync(ProfileSyncRequest request) {
        profiles.upsert(request.userId(), nullToEmpty(request.email()), nullToEmpty(request.nickname()),
                request.isAdmin(), FREE_MINUTES, FREE_CREDITS, FREE_RESUME_CREDITS);
        return ProfileView.of(require(request.userId()));
    }

    @Transactional(readOnly = true)
    public Map<String, Boolean> accountStatuses(List<String> ids) {
        return profiles.findAllById(ids).stream().collect(java.util.stream.Collectors.toMap(
                UserProfile::getId, UserProfile::isActive));
    }

    @Transactional
    public ProfileView profile(String userId) {
        return ProfileView.of(loadOrCreate(userId));
    }

    @Transactional
    public ProfileView rename(String userId, String nickname) {
        UserProfile profile = loadOrCreate(userId);
        profile.rename(nickname);
        return ProfileView.of(profile);
    }

    @Transactional
    public void assertCanStart(String userId) {
        UserProfile profile = loadOrCreate(userId);
        if (!profile.isActive()) {
            throw BusinessException.forbidden("账号已被停用");
        }
        if (profile.getQuotaMinutes() <= 0) {
            throw BusinessException.paymentRequired("QUOTA_EXHAUSTED", "面试额度已用完，请购买套餐后再开始");
        }
    }

    @Transactional
    public QuotaView debit(String userId, DebitRequest request) {
        UserProfile profile = lockOrCreate(userId);
        Optional<QuotaOperation> previous = operations.findById(request.operationId());
        if (previous.isPresent()) {
            return QuotaView.of(previous.get(), profile.getResumeParseCredits());
        }
        if (!profile.isActive()) {
            throw BusinessException.forbidden("账号已被停用");
        }
        if (profile.getQuotaMinutes() < request.minutes() || profile.getReportCredits() < request.credits()) {
            throw BusinessException.paymentRequired("INSUFFICIENT_QUOTA", "可用额度不足");
        }
        profile.applyDebit(request.minutes(), request.credits());
        QuotaOperation operation = new QuotaOperation(request.operationId(), userId, "DEBIT",
                request.minutes(), request.credits(), profile.getQuotaMinutes(), profile.getReportCredits());
        operations.save(operation);
        usageLogs.save(new UsageLog(userId, "DEBIT", request.minutes(), request.credits(),
                profile.getQuotaMinutes(), profile.getReportCredits(), 0, profile.getResumeParseCredits(),
                request.operationId(), request.note()));
        return QuotaView.of(operation, profile.getResumeParseCredits());
    }

    @Transactional
    public QuotaView refund(String userId, DebitRequest request) {
        UserProfile profile = lockOrCreate(userId);
        Optional<QuotaOperation> previous = operations.findById(request.operationId());
        if (previous.isPresent()) {
            return QuotaView.of(previous.get(), profile.getResumeParseCredits());
        }
        profile.applyGrant(null, null, request.minutes(), request.credits(), 0);
        QuotaOperation operation = new QuotaOperation(request.operationId(), userId, "REFUND",
                request.minutes(), request.credits(), profile.getQuotaMinutes(), profile.getReportCredits());
        operations.save(operation);
        usageLogs.save(new UsageLog(userId, "REFUND", request.minutes(), request.credits(),
                profile.getQuotaMinutes(), profile.getReportCredits(), 0, profile.getResumeParseCredits(),
                request.operationId(), request.note()));
        return QuotaView.of(operation, profile.getResumeParseCredits());
    }

    /**
     * AI 动作幂等扣减：固定扣 1 credit。简历解析从 resumeParseCredits 独立池扣除，
     * 其他 AI 动作（Offer 对比、入职计划、AI 出题）仍从 reportCredits 池扣除。
     * 流水 kind=AI_DEBIT、refId=quotaKey 供后台统计。
     */
    @Transactional
    public AiQuotaView aiDebit(String userId, AiDebitRequest request) {
        if (!QuotaKeys.ALL.contains(request.quotaKey())) {
            throw BusinessException.badRequest("UNKNOWN_QUOTA_KEY", "未知的配额项：" + request.quotaKey());
        }
        boolean resumePool = QuotaKeys.RESUME_PARSE.equals(request.quotaKey());
        UserProfile profile = lockOrCreate(userId);
        Optional<QuotaOperation> previous = operations.findById(request.operationId());
        if (previous.isPresent()) {
            return AiQuotaView.of(previous.get(), request.quotaKey());
        }
        if (!profile.isActive()) {
            throw BusinessException.forbidden("账号已被停用");
        }
        if (resumePool) {
            if (profile.getResumeParseCredits() < AI_ACTION_CREDIT) {
                throw BusinessException.paymentRequired("INSUFFICIENT_QUOTA", "简历解析次数不足，请购买套餐后再试");
            }
            profile.applyResumeDebit(AI_ACTION_CREDIT);
        } else {
            if (profile.getReportCredits() < AI_ACTION_CREDIT) {
                throw BusinessException.paymentRequired("INSUFFICIENT_QUOTA", "可用额度不足");
            }
            profile.applyDebit(0, AI_ACTION_CREDIT);
        }
        int poolBalance = resumePool ? profile.getResumeParseCredits() : profile.getReportCredits();
        QuotaOperation operation = new QuotaOperation(request.operationId(), userId, "AI_DEBIT",
                0, AI_ACTION_CREDIT, profile.getQuotaMinutes(), poolBalance);
        operations.save(operation);
        usageLogs.save(new UsageLog(userId, "AI_DEBIT", 0, resumePool ? 0 : AI_ACTION_CREDIT,
                profile.getQuotaMinutes(), profile.getReportCredits(),
                resumePool ? AI_ACTION_CREDIT : 0, profile.getResumeParseCredits(),
                request.quotaKey(), request.note()));
        return AiQuotaView.of(operation, request.quotaKey());
    }

    /**
     * AI 失败补偿退款：归还 1 次 credit 到原扣减池（简历解析退回 resumeParseCredits），
     * 流水 kind=AI_REFUND（不计入调用量统计）。
     * 幂等键 = 原扣减 operationId + ":refund"，重复退款只生效一次。
     */
    @Transactional
    public AiQuotaView aiRefund(String userId, AiDebitRequest request) {
        if (!QuotaKeys.ALL.contains(request.quotaKey())) {
            throw BusinessException.badRequest("UNKNOWN_QUOTA_KEY", "未知的配额项：" + request.quotaKey());
        }
        boolean resumePool = QuotaKeys.RESUME_PARSE.equals(request.quotaKey());
        UserProfile profile = lockOrCreate(userId);
        Optional<QuotaOperation> previous = operations.findById(request.operationId());
        if (previous.isPresent()) {
            return AiQuotaView.of(previous.get(), request.quotaKey());
        }
        if (resumePool) {
            profile.applyResumeGrant(AI_ACTION_CREDIT);
        } else {
            profile.applyGrant(null, null, 0, AI_ACTION_CREDIT, 0);
        }
        int poolBalance = resumePool ? profile.getResumeParseCredits() : profile.getReportCredits();
        QuotaOperation operation = new QuotaOperation(request.operationId(), userId, "AI_REFUND",
                0, AI_ACTION_CREDIT, profile.getQuotaMinutes(), poolBalance);
        operations.save(operation);
        usageLogs.save(new UsageLog(userId, "AI_REFUND", 0, resumePool ? 0 : AI_ACTION_CREDIT,
                profile.getQuotaMinutes(), profile.getReportCredits(),
                resumePool ? AI_ACTION_CREDIT : 0, profile.getResumeParseCredits(),
                request.quotaKey(), request.note()));
        return AiQuotaView.of(operation, request.quotaKey());
    }

    /**
     * AI 动作调用量统计：按 quotaKey 聚合（后台管道统计消费）。
     */
    @Transactional(readOnly = true)
    public Map<String, Long> aiUsageStats() {
        Map<String, Long> result = new LinkedHashMap<>();
        for (Object[] row : usageLogs.countGroupedByRefId("AI_DEBIT")) {
            result.put((String) row[0], ((Number) row[1]).longValue());
        }
        return result;
    }

    @Transactional
    public ProfileView grant(GrantRequest request) {
        UserProfile profile = lockOrCreate(request.userId());
        String operationId = "grant:" + request.refId();
        if (operations.findById(operationId).isPresent()) {
            return ProfileView.of(profile);
        }
        Instant expiresAt = null;
        if (request.durationDays() != null && request.durationDays() > 0) {
            Instant base = Optional.ofNullable(profile.getPlanExpiresAt())
                    .filter(expires -> expires.isAfter(Instant.now()))
                    .orElseGet(Instant::now);
            expiresAt = base.plus(request.durationDays(), ChronoUnit.DAYS);
        }
        profile.applyGrant(request.plan(), expiresAt, request.minutes(), request.credits(),
                request.resumeParseCredits());
        operations.save(new QuotaOperation(operationId, request.userId(), "GRANT", -request.minutes(),
                -request.credits(), profile.getQuotaMinutes(), profile.getReportCredits()));
        usageLogs.save(new UsageLog(request.userId(), "GRANT", request.minutes(), request.credits(),
                profile.getQuotaMinutes(), profile.getReportCredits(), request.resumeParseCredits(),
                profile.getResumeParseCredits(), request.refId(), "套餐发放：" + request.plan()));
        return ProfileView.of(profile);
    }

    @Transactional
    public ProfileView adminUpdate(String userId, AdminUpdateRequest request) {
        UserProfile profile = lockOrCreate(userId);
        Instant expiresAt = null;
        if (request.durationDays() != null && request.durationDays() > 0) {
            expiresAt = Instant.now().plus(request.durationDays(), ChronoUnit.DAYS);
        }
        int beforeMinutes = profile.getQuotaMinutes();
        int beforeCredits = profile.getReportCredits();
        int beforeResumeCredits = profile.getResumeParseCredits();
        profile.updateAdminFields(request.plan(), expiresAt, request.quotaMinutes(), request.reportCredits(),
                request.resumeParseCredits(), request.active());
        int deltaMinutes = profile.getQuotaMinutes() - beforeMinutes;
        int deltaCredits = profile.getReportCredits() - beforeCredits;
        int deltaResumeCredits = profile.getResumeParseCredits() - beforeResumeCredits;
        if (deltaMinutes != 0 || deltaCredits != 0 || deltaResumeCredits != 0) {
            // 管理员调整记录带符号差值，便于用户在权益流水中看到增减方向。
            usageLogs.save(new UsageLog(userId, "ADMIN_ADJUST", deltaMinutes, deltaCredits,
                    profile.getQuotaMinutes(), profile.getReportCredits(), deltaResumeCredits,
                    profile.getResumeParseCredits(), "admin", "管理员调整权益"));
        }
        return ProfileView.of(profile);
    }

    @Transactional(readOnly = true)
    public PageView<ProfileView> search(String keyword, int page, int size) {
        int safePage = Math.max(page, 0);
        int safeSize = Math.min(Math.max(size, 1), 100);
        Page<UserProfile> result = profiles.search(keyword == null ? "" : keyword,
                PageRequest.of(safePage, safeSize, Sort.by(Sort.Direction.DESC, "createdAt")));
        return new PageView<>(result.getContent().stream().map(ProfileView::of).toList(),
                result.getTotalElements(), safePage, safeSize);
    }

    @Transactional(readOnly = true)
    public List<UsageLogView> usageLogs(String userId, int limit) {
        int safeLimit = Math.min(Math.max(limit, 1), 200);
        return usageLogs.findByUserIdOrderByCreatedAtDesc(userId, PageRequest.of(0, safeLimit))
                .stream().map(UsageLogView::of).toList();
    }

    @Transactional(readOnly = true)
    public Map<String, Object> stats() {
        return Map.of(
                "totalUsers", profiles.count(),
                "activeUsers", profiles.countByActiveTrue(),
                "debitedMinutes", usageLogs.sumDebitedMinutes(),
                "debitedCredits", usageLogs.sumDebitedCredits());
    }

    @Transactional(readOnly = true)
    public Map<String, Long> dailyRegistrations(Instant start, Instant end) {
        Map<String, Long> result = new LinkedHashMap<>();
        profiles.dailyRegistrations(start, end).forEach(row -> result.put((String) row[0], ((Number) row[1]).longValue()));
        return result;
    }

    private UserProfile require(String userId) {
        return profiles.findById(userId)
                .orElseThrow(() -> BusinessException.notFound("PROFILE_NOT_FOUND", "用户不存在"));
    }

    private UserProfile loadOrCreate(String userId) {
        Optional<UserProfile> existing = profiles.findById(userId);
        if (existing.isPresent()) {
            return existing.get();
        }
        profiles.upsert(userId, "", "", false, FREE_MINUTES, FREE_CREDITS, FREE_RESUME_CREDITS);
        return require(userId);
    }

    private UserProfile lockOrCreate(String userId) {
        Optional<UserProfile> locked = profiles.findForUpdate(userId);
        if (locked.isPresent()) {
            return locked.get();
        }
        profiles.upsert(userId, "", "", false, FREE_MINUTES, FREE_CREDITS, FREE_RESUME_CREDITS);
        return profiles.findForUpdate(userId)
                .orElseThrow(() -> BusinessException.notFound("PROFILE_NOT_FOUND", "用户不存在"));
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }
}
