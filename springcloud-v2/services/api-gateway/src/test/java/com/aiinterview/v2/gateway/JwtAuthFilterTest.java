package com.aiinterview.v2.gateway;

import com.aiinterview.v2.common.security.GatewaySignature;
import com.aiinterview.v2.common.security.JwtService;
import com.aiinterview.v2.common.security.SecurityHeaders;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class JwtAuthFilterTest {
    private final JwtService jwt = new JwtService("test-only-jwt-placeholder", Duration.ofMinutes(10));
    private final GatewaySignature signer = new GatewaySignature("test-only-gateway-placeholder", Duration.ofMinutes(5));
    private final AdminAccessClient access = mock(AdminAccessClient.class);
    private final JwtAuthFilter filter = new JwtAuthFilter(jwt, signer, access);

    @Test
    void resolvesPermissionsAgainAfterRevocationEvenWithSameToken() {
        when(access.resolve("member")).thenReturn(Mono.just(new AdminAccessClient.Access(false, List.of("questions.read"))),
                Mono.just(new AdminAccessClient.Access(false, List.of())));
        var chain = mock(GatewayFilterChain.class);
        var received = new AtomicReference<org.springframework.http.HttpHeaders>();
        String token = token("USER");
        var first = exchange("/api/v2/admin/questions", token);
        filter.filter(first, forwarded -> {
            received.set(forwarded.getRequest().getHeaders());
            return Mono.empty();
        }).block();
        var headers = received.get();
        assertThat(headers.getFirst(SecurityHeaders.USER_ROLE)).isEqualTo("USER");
        assertThat(headers.getFirst(SecurityHeaders.USER_PERMISSIONS)).isEqualTo("questions.read");
        assertThat(headers.getFirst(SecurityHeaders.INTERNAL_TOKEN)).isNull();
        assertThat(signer.verify("member", "USER", Long.parseLong(headers.getFirst(SecurityHeaders.USER_TIMESTAMP)),
                "questions.read", headers.getFirst(SecurityHeaders.USER_SIGNATURE))).isTrue();

        var second = exchange("/api/v2/admin/questions", token);
        filter.filter(second, chain).block();
        assertThat(second.getResponse().getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        verifyNoInteractions(chain);
    }

    @Test
    void doesNotUseJwtRoleAsFallbackWhenAuthorizationIsUnavailable() {
        when(access.resolve("member")).thenReturn(Mono.error(new IllegalStateException("unavailable")));
        var request = exchange("/api/v2/admin/questions", token("ADMIN"));
        var chain = mock(GatewayFilterChain.class);
        filter.filter(request, chain).block();
        assertThat(request.getResponse().getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        verifyNoInteractions(chain);
    }

    @Test
    void normalPracticeAndSelfAccessDoNotDependOnGatewayAuthorizationLookup() {
        var token = token("USER");
        for (String path : List.of("/api/v2/questions/practice-sessions", "/api/v2/admin/rbac/me")) {
            filter.filter(exchange(path, token), forwarded -> {
                assertThat(forwarded.getRequest().getHeaders().getFirst(SecurityHeaders.USER_ROLE)).isEqualTo("USER");
                return Mono.empty();
            }).block();
        }
        verifyNoInteractions(access);
    }

    private String token(String role) {
        return jwt.issue("member", "member@example.test", role);
    }

    private MockServerWebExchange exchange(String path, String token) {
        return MockServerWebExchange.from(MockServerHttpRequest.get(path)
                .header("Authorization", "Bearer " + token)
                .header(SecurityHeaders.USER_PERMISSIONS, "questions.write")
                .header(SecurityHeaders.INTERNAL_TOKEN, "untrusted-client-value").build());
    }
}
