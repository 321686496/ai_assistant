package com.aiinterview.v2.common.web;

import com.aiinterview.v2.common.security.AdminPermission;
import com.aiinterview.v2.common.security.GatewaySignature;
import com.aiinterview.v2.common.security.SecurityHeaders;
import com.aiinterview.v2.common.security.UserContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * 校验网关写入的身份签名，拒绝客户端直接伪造 X-User-Id。
 */
public class IdentityFilter extends OncePerRequestFilter implements Ordered {

    private static final String UNAUTHORIZED_BODY =
            "{\"success\":false,\"data\":null,\"error\":{\"code\":\"UNAUTHORIZED\",\"message\":\"身份签名无效\"}}";

    private final GatewaySignature gatewaySignature;

    public IdentityFilter(GatewaySignature gatewaySignature) {
        this.gatewaySignature = gatewaySignature;
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 10;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return "OPTIONS".equalsIgnoreCase(request.getMethod())
                || request.getRequestURI().startsWith("/internal/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String userId = request.getHeader(SecurityHeaders.USER_ID);
        if (userId == null || userId.isBlank()) {
            chain.doFilter(request, response);
            return;
        }
        String role = request.getHeader(SecurityHeaders.USER_ROLE);
        String timestampHeader = request.getHeader(SecurityHeaders.USER_TIMESTAMP);
        String signature = request.getHeader(SecurityHeaders.USER_SIGNATURE);
        String permissions = java.util.Objects.toString(request.getHeader(SecurityHeaders.USER_PERMISSIONS), "");
        long timestamp;
        try {
            timestamp = Long.parseLong(timestampHeader);
        } catch (NumberFormatException e) {
            reject(response);
            return;
        }
        if (!gatewaySignature.verify(userId, role, timestamp, permissions, signature)) {
            reject(response);
            return;
        }
        var verifiedPermissions = java.util.EnumSet.noneOf(AdminPermission.class);
        for (String code : permissions.split(",")) {
            AdminPermission.fromCode(code).ifPresent(verifiedPermissions::add);
        }
        try {
            UserContext.set(new UserContext.CurrentUser(userId, role, verifiedPermissions));
            chain.doFilter(request, response);
        } finally {
            UserContext.clear();
        }
    }

    private void reject(HttpServletResponse response) throws IOException {
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write(UNAUTHORIZED_BODY);
    }
}
