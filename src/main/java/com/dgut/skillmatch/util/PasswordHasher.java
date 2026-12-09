package com.dgut.skillmatch.util;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.regex.Pattern;

/**
 * 口令哈希:PBKDF2WithHmacSHA256,120000 轮,256 位输出,每用户独立随机盐。
 * 存储格式:pbkdf2_sha256$120000$<saltBase64>$<hashBase64>
 * 校验使用恒定时间比较,避免时序侧信道。
 */
public final class PasswordHasher {
    public static final int ITERATIONS = 120_000;
    public static final int KEY_BITS = 256;
    private static final Pattern STORED = Pattern.compile(
            "pbkdf2_sha256\\$(\\d+)\\$([A-Za-z0-9+/=]+)\\$([A-Za-z0-9+/=]+)");
    private static final SecureRandom RANDOM = new SecureRandom();

    private PasswordHasher() {
    }

    /** 生成随机盐并哈希口令。 */
    public static String hash(String password) {
        byte[] salt = new byte[16];
        RANDOM.nextBytes(salt);
        byte[] dk = pbkdf2(password, salt, ITERATIONS);
        Base64.Encoder enc = Base64.getEncoder();
        return "pbkdf2_sha256$" + ITERATIONS + "$" + enc.encodeToString(salt)
                + "$" + enc.encodeToString(dk);
    }

    /** 校验口令是否匹配存储的哈希串;存储格式非法时按不匹配处理。 */
    public static boolean verify(String password, String stored) {
        if (password == null || stored == null) {
            return false;
        }
        var m = STORED.matcher(stored);
        if (!m.matches()) {
            return false;
        }
        int iterations = Integer.parseInt(m.group(1));
        byte[] salt = Base64.getDecoder().decode(m.group(2));
        byte[] expected = Base64.getDecoder().decode(m.group(3));
        byte[] actual = pbkdf2(password, salt, iterations);
        return MessageDigest.isEqual(expected, actual);
    }

    private static byte[] pbkdf2(String password, byte[] salt, int iterations) {
        try {
            PBEKeySpec spec = new PBEKeySpec(
                    password.toCharArray(), salt, iterations, KEY_BITS);
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                    .generateSecret(spec)
                    .getEncoded();
        } catch (Exception e) {
            throw new IllegalStateException("口令哈希计算失败", e);
        }
    }
}