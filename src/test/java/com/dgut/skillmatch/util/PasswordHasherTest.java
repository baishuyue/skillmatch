package com.dgut.skillmatch.util;

import com.dgut.skillmatch.exception.ValidationException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 11.2 密码用例(单元,无 DB):
 * 正确密码 / 错误密码 / 相同密码不同盐 / 空密码。
 */
class PasswordHasherTest {

    private static final String RAW = "Demo#Pass123";

    @Test
    @DisplayName("正确密码:verify 通过")
    void verifyCorrectPassword() {
        String stored = PasswordHasher.hash(RAW);
        assertTrue(PasswordHasher.verify(RAW, stored), "正确口令应校验通过");
    }

    @Test
    @DisplayName("错误密码:verify 失败")
    void verifyWrongPassword() {
        String stored = PasswordHasher.hash(RAW);
        assertFalse(PasswordHasher.verify("Demo#Pass124", stored), "错误口令应校验失败");
        assertFalse(PasswordHasher.verify(RAW.toLowerCase(), stored), "大小写不同应视为不同口令");
    }

    @Test
    @DisplayName("相同密码不同盐:两次哈希结果不同,且都能通过校验")
    void samePasswordDifferentSalt() {
        String first = PasswordHasher.hash(RAW);
        String second = PasswordHasher.hash(RAW);
        assertNotEquals(first, second, "独立随机盐 → 相同口令两次哈希应不同");
        assertTrue(PasswordHasher.verify(RAW, first));
        assertTrue(PasswordHasher.verify(RAW, second), "两条哈希都应能通过校验");
        assertTrue(first.startsWith("pbkdf2_sha256$" + PasswordHasher.ITERATIONS + "$"),
                "存储格式:pbkdf2_sha256$120000$salt$hash");
    }

    @Test
    @DisplayName("空密码:入口层被拒绝,verify 对 null/空串返回不通过")
    void emptyPasswordRejected() {
        // 入口防线:注册/登录前的口令校验(8-64 位)不允许空口令。
        assertThrows(ValidationException.class,
                () -> ValidationUtils.requirePassword(null), "null 口令应被拒绝");
        assertThrows(ValidationException.class,
                () -> ValidationUtils.requirePassword(""), "空串口令应被拒绝");
        // 哈希层防线:verify 对 null/空口令一律不匹配,不抛异常。
        String stored = PasswordHasher.hash(RAW);
        assertFalse(PasswordHasher.verify(null, stored), "null 口令按不匹配处理");
        assertFalse(PasswordHasher.verify("", stored), "空串口令按不匹配处理");
        assertFalse(PasswordHasher.verify(RAW, null), "null 存储串按不匹配处理");
        assertFalse(PasswordHasher.verify(RAW, "not-a-valid-format"), "非法存储格式按不匹配处理");
    }

    @Test
    @DisplayName("5 v2.0(P0-1)首尾空格密码:校验层拒绝,哈希层忠实原样")
    void leadingTrailingSpacePasswordRejectedAndHashedVerbatim() {
        // 注册口径:8-64 位且首尾不能有空格(v2.0 拒绝,杜绝"注册成功但永远登录不上")。
        assertThrows(ValidationException.class,
                () -> ValidationUtils.requirePassword(" abc12345 "),
                "首尾空格口令应被校验层拒绝");
        assertThrows(ValidationException.class,
                () -> ValidationUtils.requirePassword(" abc12345"),
                "仅首部空格也应被拒绝");
        assertThrows(ValidationException.class,
                () -> ValidationUtils.requirePassword("abc12345 "),
                "仅尾部空格也应被拒绝");
        // 哈希层忠实原样(不 trim):同一原样口令可验证,去空格版本不通过。
        String stored = PasswordHasher.hash(" abc12345 ");
        assertTrue(PasswordHasher.verify(" abc12345 ", stored),
                "哈希层不做 trim:原样口令可验证");
        assertFalse(PasswordHasher.verify("abc12345", stored),
                "带空格与去空格是不同口令");
    }
}