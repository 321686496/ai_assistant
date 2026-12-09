package com.aiinterview.v2.common.security;

/**
 * JWT 校验失败。
 */
public class JwtVerificationException extends RuntimeException {

    public JwtVerificationException(String message) {
        super(message);
    }
}
