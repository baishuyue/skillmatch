package com.dgut.skillmatch.qa;

import com.dgut.skillmatch.DbFixture;
import com.dgut.skillmatch.database.ConnectionManager;
import com.dgut.skillmatch.database.TransactionManager;
import com.dgut.skillmatch.exception.AuthenticationException;
import com.dgut.skillmatch.exception.ValidationException;
import com.dgut.skillmatch.model.EducationLevel;
import com.dgut.skillmatch.repository.StudentDao;
import com.dgut.skillmatch.repository.UserDao;
import com.dgut.skillmatch.service.AuthService;
import com.dgut.skillmatch.service.Session;
import com.dgut.skillmatch.util.ValidationUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P8-A QA 对抗性测试:密码面(P0-1 空格三态与 Unicode 边界;P8-B P1-4 复杂度同步后的口径)。
 *
 * <p>口径实测结论(报告用):
 * <ul>
 * <li>纯空格密码长度 ≥ 8(过 .{8,64})后由「首尾空格」规则拒绝,7 个以内由「长度」规则
 *     拒绝——长度检查在前,文案边界恰在 8 个空格;</li>
 * <li>P8-B(GAP-17 关闭)在长度之上叠加复杂度:还须「至少一个英文字母 + 一个数字」,
 *     检查顺序 长度 → 首尾空格 → 复杂度;纯数字/纯字母/纯中文改由复杂度规则拒绝;</li>
 * <li>trim 剥离的不止空格:所有 ≤ U+0020 的字符(tab 等)都算「首尾空格」,
 *     文案统一为「不能以空格开头或结尾」;</li>
 * <li>U+00A0(不间断空格)&gt; U+0020,不被 trim 剥离 → 不算首尾空格,
 *     注册登录原样一致,不产生不可登录账号;</li>
 * <li>登录侧密码无格式校验(null → 空串兜底),纯走哈希比对失败 → AUTH-001;
 *     登录用户名仍 trim(注册侧空格用户名被正则拒绝,无不对称)。</li>
 * </ul>
 *
 * <p>夹具用户 tp8a 前缀(用户名正则不允许连字符,不在 wipeTestRows 的 t-% 通配内),
 * @BeforeAll/@AfterAll 自清 tp8a 行再走 DbFixture.wipeTestRows()。
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class P8aBrutalPasswordTest {

    private static final String MAIN_USER = "tp8a01";
    private static final String MIDDLE_SPACE_PASSWORD = "abc 12345";
    /** U+00A0(不间断空格)不在 trim 剥离范围,长度 9 → 通过校验。 */
    private static final String NBSP_LEADING_PASSWORD = " abc12345";
    private static long seededUserId;

    @BeforeAll
    static void seedFixture() {
        DbFixture.wipeTestRows();
        wipeTp8aRows();
        long studentId = authService().register(MAIN_USER, MIDDLE_SPACE_PASSWORD,
                "20248011", "中间空格生", null, "2024级",
                EducationLevel.BACHELOR, 2028, null);
        assertTrue(studentId > 0, "中间空格密码应可注册(前置)");
        seededUserId = DbFixture.queryLong(
                "SELECT id FROM users WHERE username = '" + MAIN_USER + "'");
        assertTrue(seededUserId > 0, "注册后 users 行存在(前置)");
    }

    @AfterAll
    static void cleanUp() {
        wipeTp8aRows();
        DbFixture.wipeTestRows();
    }

    // ------------------------------------------------------------ 单元:纯空格三态

    @Test
    @Order(1)
    @DisplayName("纯空格密码:≥8 个空格由「空格」规则拒;7 个以内由「长度」规则拒(边界在 8)")
    void pureSpacePasswordRejectedWithCorrectMessage() {
        // 8/16 个空格:长度 8-64 规则放行(. 匹配空格),首尾空格规则拒绝 → 文案是「空格」。
        for (String pureSpace : new String[]{"        ", "                "}) {
            ValidationException ex = assertThrows(ValidationException.class,
                    () -> ValidationUtils.requirePassword(pureSpace),
                    "纯空格密码应被拒绝(长度 " + pureSpace.length() + ")");
            assertTrue(ex.getMessage().contains("空格"),
                    "8+ 个空格应报「空格」文案: " + ex.getMessage());
        }
        // 前导 / 尾随 / 前后混合空格(内容本合法)→ 空格文案。
        for (String padded : new String[]{" abc12345", "abc12345 ", " abc12345 ", " abc 12345"}) {
            ValidationException ex = assertThrows(ValidationException.class,
                    () -> ValidationUtils.requirePassword(padded), "首尾空格应拒绝: [" + padded + "]");
            assertTrue(ex.getMessage().contains("空格"),
                    "首尾空格文案: " + ex.getMessage());
        }
        // 边界切分:7 个空格长度不足 → 「长度」文案先行;9 个空格 → 「空格」文案。
        ValidationException seven = assertThrows(ValidationException.class,
                () -> ValidationUtils.requirePassword("       "), "7 个空格长度不足");
        assertTrue(seven.getMessage().contains("8-64"),
                "不足 8 个字符报长度(不是空格): " + seven.getMessage());
        ValidationException nine = assertThrows(ValidationException.class,
                () -> ValidationUtils.requirePassword("         "), "9 个空格过长度规则");
        assertTrue(nine.getMessage().contains("空格"),
                "9 个空格过长度后由空格规则拒绝: " + nine.getMessage());
    }

    @Test
    @Order(2)
    @DisplayName("null / 空串 / 双空格密码 → 长度规则拒绝,无 NPE(null 走短路分支)")
    void nullAndEmptyRejectedByLengthWithoutNpe() {
        // null:第一个条件短路,不会把 null 传进 matcher(实测无 NPE)。
        ValidationException nullEx = assertThrows(ValidationException.class,
                () -> ValidationUtils.requirePassword(null), "null 密码应被拒绝");
        assertTrue(nullEx.getMessage().contains("8-64"), "null 报长度文案: " + nullEx.getMessage());
        ValidationException emptyEx = assertThrows(ValidationException.class,
                () -> ValidationUtils.requirePassword(""), "空串密码应被拒绝");
        assertTrue(emptyEx.getMessage().contains("8-64"), "空串报长度文案: " + emptyEx.getMessage());
        ValidationException twoSpaces = assertThrows(ValidationException.class,
                () -> ValidationUtils.requirePassword("  "), "双空格长度不足应被拒绝");
        assertTrue(twoSpaces.getMessage().contains("8-64"),
                "双空格先触发长度规则(长度检查在前): " + twoSpaces.getMessage());
    }

    // ------------------------------------------------------------ 单元:合法边界

    @Test
    @Order(3)
    @DisplayName("中间空格放行;纯数字/纯字母/纯中文按「复杂度」拒;长度上下限按「长度」拒(GAP-17)")
    void middleSpaceUnicodeAndLengthBounds() {
        // 中间空格合法(P0-1 只拒首尾),字母数字齐备 → 放行。
        assertDoesNotThrow(() -> ValidationUtils.requirePassword("abc 12345"));
        assertDoesNotThrow(() -> ValidationUtils.requirePassword("a 12345 6b"));
        // 纯数字(中间空格):长度/空格规则都过,由「复杂度」规则拒绝。
        ValidationException digitsOnly = assertThrows(ValidationException.class,
                () -> ValidationUtils.requirePassword("1 23456 78"),
                "纯数字密码应被拒绝");
        assertTrue(digitsOnly.getMessage().contains("字母"),
                "纯数字报复杂度文案: " + digitsOnly.getMessage());
        // Unicode 密码:无英文字母/数字,改由「复杂度」规则拒绝(GAP-17)。
        ValidationException cjk = assertThrows(ValidationException.class,
                () -> ValidationUtils.requirePassword("密码一二三四五六"),
                "纯中文密码应被拒绝");
        assertTrue(cjk.getMessage().contains("字母"),
                "纯中文报复杂度文案: " + cjk.getMessage());
        ValidationException cjkSpace = assertThrows(ValidationException.class,
                () -> ValidationUtils.requirePassword("密 码一二三四五六"),
                "纯中文+中间空格同样无字母数字,应拒绝");
        assertTrue(cjkSpace.getMessage().contains("字母"),
                "9 个 Unicode 字符(含中间空格)报复杂度文案: " + cjkSpace.getMessage());
        // 长度闭区间边界:恰好 64 放行(a1 交替满足复杂度),65 拒绝。
        assertDoesNotThrow(() -> ValidationUtils.requirePassword("a1".repeat(32)));
        ValidationException letter64 = assertThrows(ValidationException.class,
                () -> ValidationUtils.requirePassword("x".repeat(64)),
                "64 位纯字母应被复杂度规则拒绝");
        assertTrue(letter64.getMessage().contains("字母"),
                "64 位纯字母报复杂度文案: " + letter64.getMessage());
        ValidationException cjk64 = assertThrows(ValidationException.class,
                () -> ValidationUtils.requirePassword("密".repeat(64)),
                "64 位纯中文无字母数字,应拒绝");
        assertTrue(cjk64.getMessage().contains("字母"),
                "64 位纯中文报复杂度文案: " + cjk64.getMessage());
        ValidationException over65 = assertThrows(ValidationException.class,
                () -> ValidationUtils.requirePassword("a".repeat(65)), "65 字符拒绝");
        assertTrue(over65.getMessage().contains("8-64"));
        ValidationException cjk65 = assertThrows(ValidationException.class,
                () -> ValidationUtils.requirePassword("密".repeat(65)), "65 个 Unicode 字符拒绝");
        assertTrue(cjk65.getMessage().contains("8-64"));
        ValidationException unicodeShort = assertThrows(ValidationException.class,
                () -> ValidationUtils.requirePassword("密码一二三四五"), "7 个 Unicode 字符拒绝");
        assertTrue(unicodeShort.getMessage().contains("8-64"));
    }

    @Test
    @Order(4)
    @DisplayName("首尾 tab 也被拒绝:trim 剥所有 ≤ U+0020 字符,文案统一「空格」(覆盖面大于空格)")
    void tabTreatedAsTrimSpaceToo() {
        ValidationException trailingTab = assertThrows(ValidationException.class,
                () -> ValidationUtils.requirePassword("abc12345\t"), "尾随 tab 应拒绝");
        assertTrue(trailingTab.getMessage().contains("空格"),
                "tab(trim 可剥)与空格同文案: " + trailingTab.getMessage());
        ValidationException leadingTab = assertThrows(ValidationException.class,
                () -> ValidationUtils.requirePassword("\tabc12345"), "前导 tab 应拒绝");
        assertTrue(leadingTab.getMessage().contains("空格"),
                "前导 tab 同样报空格文案: " + leadingTab.getMessage());
    }

    // ------------------------------------------------------------ 集成:注册/登录原样往返

    @Test
    @Order(5)
    @DisplayName("U+00A0 前缀密码:不算首尾空格(trim 只剥 ≤ U+0020),注册原样登录成功")
    void nbspLeadingPasswordNotStrippedAndRoundTrips() {
        // U+00A0 不被 trim 剥离 → 校验通过(口径:NBSP 不算「空格」)。
        assertDoesNotThrow(() -> ValidationUtils.requirePassword(NBSP_LEADING_PASSWORD),
                "U+00A0 前缀密码应通过校验(trim 只剥 ≤ U+0020)");
        long studentId = authService().register("tp8a02", NBSP_LEADING_PASSWORD,
                "20248012", "不间断生", null, "2024级", EducationLevel.BACHELOR, 2028, null);
        assertTrue(studentId > 0, "NBSP 前缀密码应可注册");
        Session raw = authService().login("tp8a02", NBSP_LEADING_PASSWORD);
        assertEquals("tp8a02", raw.username(), "注册密码原样(含 NBSP)登录成功");
        // 去 NBSP 版本与哈希不一致 → AUTH-001(注册/登录统一不 trim)。
        AuthenticationException stripped = assertThrows(AuthenticationException.class,
                () -> authService().login("tp8a02", "abc12345"),
                "去掉 NBSP 的密码应登录失败");
        assertEquals("AUTH-001", stripped.getErrorCode());
    }

    @Test
    @Order(6)
    @DisplayName("中间空格密码往返:原样登录成;去空格/加空格登录 AUTH-001;纯空格密码登录 AUTH-001")
    void middleSpacePasswordRoundTrip() {
        // 原样(含中间空格)→ 登录成功;用户 id 与注册一致。
        Session session = authService().login(MAIN_USER, MIDDLE_SPACE_PASSWORD);
        assertEquals(seededUserId, session.userId(), "注册密码原样登录成功,同一用户");
        // 登录侧不 trim 密码:去空格版 / 首尾空格版都 AUTH-001。
        AuthenticationException noSpace = assertThrows(AuthenticationException.class,
                () -> authService().login(MAIN_USER, "abc12345"),
                "去中间空格的密码登录失败(不 trim)");
        assertEquals("AUTH-001", noSpace.getErrorCode());
        AuthenticationException padded = assertThrows(AuthenticationException.class,
                () -> authService().login(MAIN_USER, " abc12345 "),
                "首尾空格密码登录失败");
        assertEquals("AUTH-001", padded.getErrorCode());
        // 登录侧无密码格式校验:纯空格密码直接走哈希比对失败 → AUTH-001(不是 VAL 文案)。
        AuthenticationException pureSpace = assertThrows(AuthenticationException.class,
                () -> authService().login(MAIN_USER, "        "),
                "8 个空格密码登录:哈希比对失败");
        assertEquals("AUTH-001", pureSpace.getErrorCode());
        // 注册侧拦截纯空格密码且不落库。
        ValidationException registerSpace = assertThrows(ValidationException.class,
                () -> authService().register("tp8a09", "        ", "20248019",
                        "纯空格生", null, "2024级", EducationLevel.BACHELOR, 2028, null),
                "纯空格密码注册被拒");
        assertTrue(registerSpace.getMessage().contains("空格"),
                "注册侧纯空格密码文案: " + registerSpace.getMessage());
        assertEquals(0, DbFixture.count("users", "WHERE username = 'tp8a09'"),
                "被拒注册不落 users 行");
    }

    @Test
    @Order(7)
    @DisplayName("登录用户名仍 trim(前后空格可登录);注册侧空格用户名被正则拒绝(无不对称)")
    void usernameStillTrimmedAtLogin() {
        Session leading = authService().login(" " + MAIN_USER, MIDDLE_SPACE_PASSWORD);
        assertEquals("tp8a01", leading.username(), "前导空格用户名被 trim 后命中");
        Session trailing = authService().login(MAIN_USER + " ", MIDDLE_SPACE_PASSWORD);
        assertEquals("tp8a01", trailing.username(), "尾随空格用户名被 trim 后命中");
        // 注册侧:空格用户名直接被正则拒绝(用户名 trim 只存在于登录查询)。
        ValidationException registerPadded = assertThrows(ValidationException.class,
                () -> authService().register(" tp8a08", "abc12345", "20248018",
                        "空格用户", null, "2024级", EducationLevel.BACHELOR, 2028, null),
                "空格用户名注册被拒");
        assertTrue(registerPadded.getMessage().contains("用户名"),
                "空格用户名文案: " + registerPadded.getMessage());
        assertEquals(0, DbFixture.count("users", "WHERE username = ' tp8a08'"),
                "空格用户名不落库(username 列不可能存带空格值)");
    }

    // ------------------------------------------------------------ 装配与清理

    /** 自清 tp8a 前缀行(用户名无连字符,不在 wipeTestRows 的 t-% 通配内;幂等)。
     * 先删画像关联行再删学生/用户行(与 DbFixture.wipeInside 同序)。 */
    private static void wipeTp8aRows() {
        DbFixture.manager().withConn(conn -> {
            DbFixture.guard(conn);
            try (var st = conn.createStatement()) {
                st.execute("DELETE FROM match_results WHERE student_id IN"
                        + " (SELECT s.id FROM students s JOIN users u ON s.user_id = u.id"
                        + "  WHERE u.username LIKE 'tp8a%')");
                st.execute("DELETE FROM recommendation_runs WHERE student_id IN"
                        + " (SELECT s.id FROM students s JOIN users u ON s.user_id = u.id"
                        + "  WHERE u.username LIKE 'tp8a%')");
                st.execute("DELETE FROM career_preferences WHERE student_id IN"
                        + " (SELECT s.id FROM students s JOIN users u ON s.user_id = u.id"
                        + "  WHERE u.username LIKE 'tp8a%')");
                st.execute("DELETE FROM student_certificates WHERE student_id IN"
                        + " (SELECT s.id FROM students s JOIN users u ON s.user_id = u.id"
                        + "  WHERE u.username LIKE 'tp8a%')");
                st.execute("DELETE FROM student_experiences WHERE student_id IN"
                        + " (SELECT s.id FROM students s JOIN users u ON s.user_id = u.id"
                        + "  WHERE u.username LIKE 'tp8a%')");
                st.execute("DELETE FROM student_projects WHERE student_id IN"
                        + " (SELECT s.id FROM students s JOIN users u ON s.user_id = u.id"
                        + "  WHERE u.username LIKE 'tp8a%')");
                st.execute("DELETE FROM student_skills WHERE student_id IN"
                        + " (SELECT s.id FROM students s JOIN users u ON s.user_id = u.id"
                        + "  WHERE u.username LIKE 'tp8a%')");
                st.execute("DELETE FROM students WHERE user_id IN"
                        + " (SELECT id FROM users WHERE username LIKE 'tp8a%')");
                st.execute("DELETE FROM users WHERE username LIKE 'tp8a%'");
            }
            return null;
        });
    }

    private static AuthService authService() {
        ConnectionManager m = DbFixture.manager();
        return new AuthService(new UserDao(m), new StudentDao(m), new TransactionManager(m));
    }
}