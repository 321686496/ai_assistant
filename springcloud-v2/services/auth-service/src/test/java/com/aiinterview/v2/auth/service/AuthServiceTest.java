package com.aiinterview.v2.auth.service;

import com.aiinterview.v2.auth.client.UserProfileClient;
import com.aiinterview.v2.auth.dto.AuthResponse;
import com.aiinterview.v2.auth.entity.UserAccount;
import com.aiinterview.v2.auth.repository.UserAccountRepository;
import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.common.security.JwtService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    @Mock
    private UserAccountRepository repository;

    @Mock
    private UserProfileClient profileClient;

    private final JwtService jwtService = new JwtService("test-secret-0123456789", Duration.ofHours(1));
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    private AuthService authService;

    @BeforeEach
    void setUp() {
        authService = new AuthService(repository, jwtService, profileClient);
    }

    @Test
    void registerNormalizesEmailAndIssuesToken() {
        when(repository.existsByEmail("alice@example.com")).thenReturn(false);
        when(repository.saveAndFlush(any(UserAccount.class))).thenAnswer(invocation -> invocation.getArgument(0));

        AuthResponse response = authService.register(" Alice@Example.COM ", "password123", " Alice ");

        assertThat(response.user().email()).isEqualTo("alice@example.com");
        assertThat(response.user().nickname()).isEqualTo("Alice");
        assertThat(response.user().role()).isEqualTo("USER");
        assertThat(jwtService.verify(response.accessToken()).userId()).isEqualTo(response.user().id());
        verify(repository).existsByEmail("alice@example.com");
    }

    @Test
    void registerRejectsDuplicateEmail() {
        when(repository.existsByEmail("alice@example.com")).thenReturn(true);

        assertThatThrownBy(() -> authService.register("alice@example.com", "password123", "Alice"))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", "EMAIL_EXISTS");
    }

    @Test
    void loginRejectsWrongPassword() {
        UserAccount account = new UserAccount("1", "alice@example.com", encoder.encode("password123"),
                "Alice", "USER", Instant.now());
        when(repository.findByEmail("alice@example.com")).thenReturn(Optional.of(account));

        assertThatThrownBy(() -> authService.login("alice@example.com", "wrong-password"))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("status", 401);
    }

    @Test
    void loginIssuesTokenForCorrectPassword() {
        UserAccount account = new UserAccount("1", "alice@example.com", encoder.encode("password123"),
                "Alice", "ADMIN", Instant.now());
        when(repository.findByEmail("alice@example.com")).thenReturn(Optional.of(account));

        AuthResponse response = authService.login("ALICE@example.com", "password123");

        assertThat(response.accessToken()).isNotBlank();
        assertThat(response.user().role()).isEqualTo("ADMIN");
    }
}
