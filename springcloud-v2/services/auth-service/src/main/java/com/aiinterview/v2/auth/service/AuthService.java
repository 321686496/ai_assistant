package com.aiinterview.v2.auth.service;

import com.aiinterview.v2.auth.client.UserProfileClient;
import com.aiinterview.v2.auth.dto.AuthResponse;
import com.aiinterview.v2.auth.dto.UserView;
import com.aiinterview.v2.auth.entity.UserAccount;
import com.aiinterview.v2.auth.repository.UserAccountRepository;
import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.common.security.JwtService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Locale;
import java.util.UUID;

@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);
    private static final String DEFAULT_ROLE = "USER";

    private final UserAccountRepository repository;
    private final JwtService jwtService;
    private final UserProfileClient profileClient;
    private final BCryptPasswordEncoder passwordEncoder = new BCryptPasswordEncoder();

    public AuthService(UserAccountRepository repository, JwtService jwtService, UserProfileClient profileClient) {
        this.repository = repository;
        this.jwtService = jwtService;
        this.profileClient = profileClient;
    }

    @Transactional
    public AuthResponse register(String email, String password, String nickname) {
        String normalizedEmail = normalize(email);
        if (repository.existsByEmail(normalizedEmail)) {
            throw BusinessException.conflict("EMAIL_EXISTS", "该邮箱已被注册");
        }
        // 昵称可选：留空时默认取邮箱前缀，与原版行为一致
        String resolvedNickname = resolveNickname(nickname, normalizedEmail);
        UserAccount account = new UserAccount(UUID.randomUUID().toString(), normalizedEmail,
                passwordEncoder.encode(password), resolvedNickname, DEFAULT_ROLE, Instant.now());
        try {
            repository.saveAndFlush(account);
        } catch (DataIntegrityViolationException e) {
            throw BusinessException.conflict("EMAIL_EXISTS", "该邮箱已被注册");
        }
        syncProfile(account);
        return authenticate(account);
    }

    @Transactional(readOnly = true)
    public AuthResponse login(String email, String password) {
        UserAccount account = repository.findByEmail(normalize(email))
                .orElseThrow(() -> BusinessException.unauthorized("邮箱或密码不正确"));
        if (!passwordEncoder.matches(password, account.getPasswordHash())) {
            throw BusinessException.unauthorized("邮箱或密码不正确");
        }
        syncProfile(account);
        return authenticate(account);
    }

    @Transactional(readOnly = true)
    public UserView profile(String userId) {
        return repository.findById(userId)
                .map(this::toView)
                .orElseThrow(() -> BusinessException.notFound("USER_NOT_FOUND", "用户不存在"));
    }

    private void syncProfile(UserAccount account) {
        try {
            profileClient.sync(new UserProfileClient.ProfileSyncCommand(account.getId(), account.getEmail(),
                    account.getNickname(), account.getRole()));
        } catch (Exception e) {
            log.warn("同步用户档案失败 userId={}：{}", account.getId(), e.getMessage());
        }
    }

    private AuthResponse authenticate(UserAccount account) {
        String token = jwtService.issue(account.getId(), account.getEmail(), account.getRole());
        return new AuthResponse(token, toView(account));
    }

    private UserView toView(UserAccount account) {
        try {
            // user-service 内部接口统一返回 ApiResponse 包装，需取 data 再映射
            UserProfileClient.ProfilePayload profile = profileClient.profile(account.getId()).data();
            if (profile != null) {
                return new UserView(profile.id(), profile.email(), profile.nickname(), account.getRole(),
                        profile.plan(), profile.planExpiresAt(), profile.quotaMinutes(),
                        profile.reportCredits(), profile.resumeParseCredits(), profile.admin());
            }
        } catch (Exception e) {
            log.warn("读取用户套餐信息失败 userId={}：{}", account.getId(), e.getMessage());
        }
        return UserView.basic(account.getId(), account.getEmail(), account.getNickname(), account.getRole());
    }

    private String normalize(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    /** 昵称为空时取邮箱前缀兜底，并限制在数据库字段长度内 */
    private String resolveNickname(String nickname, String normalizedEmail) {
        String resolved = (nickname == null || nickname.isBlank())
                ? normalizedEmail.split("@")[0]
                : nickname.trim();
        if (resolved.length() > 60) {
            resolved = resolved.substring(0, 60);
        }
        return resolved;
    }
}
