package com.aiinterview.v2.common.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * HS256 JWT 的签发与校验，网关与业务服务共用同一份密钥。
 */
public final class JwtService {

    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODER = Base64.getUrlDecoder();
    private static final String HEADER_JSON = "{\"alg\":\"HS256\",\"typ\":\"JWT\"}";
    private static final String HMAC_ALGORITHM = "HmacSHA256";

    private final byte[] secret;
    private final Duration ttl;
    private final ObjectMapper mapper = new ObjectMapper();

    public JwtService(String secret, Duration ttl) {
        if (secret == null || secret.length() < 16) {
            throw new IllegalArgumentException("JWT 密钥长度不能少于 16 个字符");
        }
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
        this.ttl = ttl;
    }

    public Duration ttl() {
        return ttl;
    }

    public String issue(String userId, String email, String role) {
        long issuedAt = Instant.now().getEpochSecond();
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("sub", userId);
        claims.put("email", email);
        claims.put("role", role);
        claims.put("iat", issuedAt);
        claims.put("exp", issuedAt + ttl.toSeconds());
        String payload;
        try {
            payload = mapper.writeValueAsString(claims);
        } catch (Exception e) {
            throw new IllegalStateException("无法序列化 JWT 载荷", e);
        }
        String signingInput = encode(HEADER_JSON.getBytes(StandardCharsets.UTF_8)) + "." + encode(payload.getBytes(StandardCharsets.UTF_8));
        return signingInput + "." + encode(sign(signingInput));
    }

    public JwtClaims verify(String token) {
        if (token == null || token.isBlank()) {
            throw new JwtVerificationException("缺少访问令牌");
        }
        String[] parts = token.split("\\.");
        if (parts.length != 3) {
            throw new JwtVerificationException("令牌格式不合法");
        }
        String signingInput = parts[0] + "." + parts[1];
        byte[] expected = sign(signingInput);
        byte[] actual;
        try {
            actual = DECODER.decode(parts[2]);
        } catch (IllegalArgumentException e) {
            throw new JwtVerificationException("令牌签名不合法");
        }
        if (!MessageDigest.isEqual(expected, actual)) {
            throw new JwtVerificationException("令牌签名不合法");
        }
        JsonNode claims;
        try {
            claims = mapper.readTree(DECODER.decode(parts[1]));
        } catch (Exception e) {
            throw new JwtVerificationException("令牌载荷不合法");
        }
        long expiresAt = claims.path("exp").asLong(0);
        if (expiresAt <= Instant.now().getEpochSecond()) {
            throw new JwtVerificationException("令牌已过期");
        }
        String userId = claims.path("sub").asText(null);
        if (userId == null || userId.isBlank()) {
            throw new JwtVerificationException("令牌缺少用户标识");
        }
        return new JwtClaims(userId, claims.path("email").asText(null), claims.path("role").asText("USER"),
                Instant.ofEpochSecond(expiresAt));
    }

    private byte[] sign(String signingInput) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(secret, HMAC_ALGORITHM));
            return mac.doFinal(signingInput.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException("无法计算 JWT 签名", e);
        }
    }

    private static String encode(byte[] bytes) {
        return ENCODER.encodeToString(bytes);
    }
}
