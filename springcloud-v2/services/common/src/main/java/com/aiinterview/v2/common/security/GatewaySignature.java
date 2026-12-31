package com.aiinterview.v2.common.security;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;

/**
 * 网关写入身份头时的 HMAC 签名，业务服务据此拒绝伪造的 X-User-Id。
 */
public final class GatewaySignature {

    private static final String HMAC_ALGORITHM = "HmacSHA256";
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODER = Base64.getUrlDecoder();

    private final byte[] secret;
    private final Duration replayWindow;

    public GatewaySignature(String secret, Duration replayWindow) {
        if (secret == null || secret.length() < 16) {
            throw new IllegalArgumentException("网关签名密钥长度不能少于 16 个字符");
        }
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
        this.replayWindow = replayWindow;
    }

    public String sign(String userId, String role, long timestampSeconds) {
        return sign(userId, role, timestampSeconds, "");
    }

    public String sign(String userId, String role, long timestampSeconds, String permissions) {
        return ENCODER.encodeToString(hmac(canonical(userId, role, timestampSeconds, permissions)));
    }

    public boolean verify(String userId, String role, long timestampSeconds, String signature) {
        return verify(userId, role, timestampSeconds, "", signature);
    }

    public boolean verify(String userId, String role, long timestampSeconds, String permissions, String signature) {
        if (userId == null || role == null || permissions == null || signature == null) {
            return false;
        }
        long drift = Math.abs(Instant.now().getEpochSecond() - timestampSeconds);
        if (drift > replayWindow.toSeconds()) {
            return false;
        }
        try {
            return MessageDigest.isEqual(hmac(canonical(userId, role, timestampSeconds, permissions)), DECODER.decode(signature));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private byte[] hmac(String canonical) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(secret, HMAC_ALGORITHM));
            return mac.doFinal(canonical.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException("无法计算网关签名", e);
        }
    }

    private static String canonical(String userId, String role, long timestampSeconds, String permissions) {
        String identity = userId + "\n" + role + "\n" + timestampSeconds;
        // Preserve the original format for identities without an explicit permission list.
        return permissions.isEmpty() ? identity : identity + "\n" + permissions;
    }
}
