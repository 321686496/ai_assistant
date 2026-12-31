package com.aiinterview.v2.common.web;

import com.aiinterview.v2.common.security.GatewaySignature;
import com.aiinterview.v2.common.security.SecurityHeaders;
import com.aiinterview.v2.common.security.UserContext;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class IdentityFilterTest {

    private final GatewaySignature signature = new GatewaySignature("test-gateway-secret-0123456789", Duration.ofMinutes(5));
    private final IdentityFilter filter = new IdentityFilter(signature);

    @Test
    void acceptsSignedIdentity() throws Exception {
        long timestamp = Instant.now().getEpochSecond();
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v2/users/me");
        request.addHeader(SecurityHeaders.USER_ID, "user-1");
        request.addHeader(SecurityHeaders.USER_ROLE, "USER");
        request.addHeader(SecurityHeaders.USER_TIMESTAMP, Long.toString(timestamp));
        request.addHeader(SecurityHeaders.USER_SIGNATURE, signature.sign("user-1", "USER", timestamp));
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, new MockFilterChain());

        assertThat(response.getStatus()).isEqualTo(200);
    }

    @Test
    void rejectsForgedIdentity() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v2/users/me");
        request.addHeader(SecurityHeaders.USER_ID, "user-1");
        request.addHeader(SecurityHeaders.USER_ROLE, "ADMIN");
        request.addHeader(SecurityHeaders.USER_TIMESTAMP, Long.toString(Instant.now().getEpochSecond()));
        request.addHeader(SecurityHeaders.USER_SIGNATURE, "forged-signature");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, new MockFilterChain());

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(UserContext.get()).isNull();
    }

    @Test
    void propagatesOnlySignedDelegatedPermissionsAndClearsContext() throws Exception {
        var request = delegatedRequest("questions.read", "questions.read");
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, (req, res) -> {
            assertThat(UserContext.get().has(com.aiinterview.v2.common.security.AdminPermission.QUESTIONS_READ)).isTrue();
            assertThat(UserContext.get().has(com.aiinterview.v2.common.security.AdminPermission.QUESTIONS_WRITE)).isFalse();
        });
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(UserContext.get()).isNull();
    }

    @Test
    void rejectsModifiedPermissions() throws Exception {
        var response = new MockHttpServletResponse();
        filter.doFilter(delegatedRequest("questions.read", "questions.write"), response, new MockFilterChain());
        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(UserContext.get()).isNull();
    }

    private MockHttpServletRequest delegatedRequest(String signed, String sent) {
        long timestamp = Instant.now().getEpochSecond();
        var request = new MockHttpServletRequest("GET", "/api/v2/admin/questions");
        request.addHeader(SecurityHeaders.USER_ID, "reader");
        request.addHeader(SecurityHeaders.USER_ROLE, "USER");
        request.addHeader(SecurityHeaders.USER_TIMESTAMP, Long.toString(timestamp));
        request.addHeader(SecurityHeaders.USER_PERMISSIONS, sent);
        request.addHeader(SecurityHeaders.USER_SIGNATURE, signature.sign("reader", "USER", timestamp, signed));
        return request;
    }

    @Test
    void rejectsExpiredSignature() throws Exception {
        long oldTimestamp = Instant.now().minus(Duration.ofMinutes(10)).getEpochSecond();
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v2/users/me");
        request.addHeader(SecurityHeaders.USER_ID, "user-1");
        request.addHeader(SecurityHeaders.USER_ROLE, "USER");
        request.addHeader(SecurityHeaders.USER_TIMESTAMP, Long.toString(oldTimestamp));
        request.addHeader(SecurityHeaders.USER_SIGNATURE, signature.sign("user-1", "USER", oldTimestamp));
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, new MockFilterChain());

        assertThat(response.getStatus()).isEqualTo(401);
    }
}
