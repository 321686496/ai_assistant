package com.aiinterview.v2.common.util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CryptoUtilTest {

    private static final String SECRET = "local-dev-internal-token-change-me";

    @Test
    void 加解密往返一致() {
        String plain = "sk-abc123XYZ";
        String enc = CryptoUtil.encrypt(plain, SECRET);
        assertNotEquals(plain, enc);
        assertEquals(plain, CryptoUtil.decrypt(enc, SECRET));
    }

    @Test
    void 相同明文两次加密结果不同_因随机IV() {
        String enc1 = CryptoUtil.encrypt("same", SECRET);
        String enc2 = CryptoUtil.encrypt("same", SECRET);
        assertNotEquals(enc1, enc2);
    }

    @Test
    void 错误密钥解密失败() {
        String enc = CryptoUtil.encrypt("secret", SECRET);
        assertThrows(Exception.class, () -> CryptoUtil.decrypt(enc, "wrong-secret"));
    }

    @Test
    void 空明文返回空串() {
        assertEquals("", CryptoUtil.encrypt("", SECRET));
        assertEquals("", CryptoUtil.decrypt("", SECRET));
    }
}
