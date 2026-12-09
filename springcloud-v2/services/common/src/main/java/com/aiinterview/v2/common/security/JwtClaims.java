package com.aiinterview.v2.common.security;

import java.time.Instant;

/**
 * 校验通过的 JWT 载荷。
 */
public record JwtClaims(String userId, String email, String role, Instant expiresAt) {

    public boolean isAdmin() {
        return "ADMIN".equalsIgnoreCase(role);
    }
}
