package com.dgut.skillmatch.service;

import com.dgut.skillmatch.DbFixture;
import com.dgut.skillmatch.database.ConnectionManager;
import com.dgut.skillmatch.database.TransactionManager;
import com.dgut.skillmatch.exception.AuthenticationException;
import com.dgut.skillmatch.exception.BusinessException;
import com.dgut.skillmatch.exception.ValidationException;
import com.dgut.skillmatch.model.EducationLevel;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.model.UserStatus;
import com.dgut.skillmatch.repository.StudentDao;
import com.dgut.skillmatch.repository.UserDao;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 认证服务补测(GAP-14:AuthService 44.8% → 补登录/注册全分支):
 * - AC-01 注册成功:入库角色 STUDENT、状态 ACTIVE,登录会话四字段一致;
 *   未选专业(major_id NULL)可注册(AC-02 增补口径);
 * - AC-03 登录失败:账号不存在 / 密码错 / null → AUTH-001;
 *   禁用 → AUTH-002;实际口径密码校验先于状态检查(禁用 + 错密 → AUTH-001,不泄露禁用状态);
 * - ST-06 密码暴力(GAP-02 关闭,P8-B P1-4):5 次失败锁定 5 分钟,
 *   锁定期内正确口令也拒(AUTH-006),到期自动解锁可登录;计数为进程内
 *   内存实现(重启失效,注入 Clock 确定性测试,不真实等待 5 分钟);
 * - AC-02 注册校验:重复用户名 VAL / 重复学号 BIZ-001 / 弱密码 / 用户名格式 /
 *   学号格式 / 姓名过短 / 毕业年份越界 / 学历未选,且失败不落库;
 * - 姓名首尾空格落库前 trim;登录用户名首尾空格被安全裁剪,
 *   密码按原始输入参与校验(v2.0 P0-1 不再 trim,首尾空格密码注册时拒绝)。
 *
 * <p>夹具用户名 tauth 前缀(用户名正则不允许连字符,不在 wipeTestRows 的 t-% 通配内,
 * 故 @BeforeAll/@AfterAll 先自清 tauth 行再走 DbFixture.wipeTestRows())。
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class AuthServiceCoverageTest {

    private static final String USERNAME = "tauth01";
    private static final String PASSWORD = "Demo@Pass123";
    private static final String STUDENT_NO = "20248101";
    private static long userId;

    @BeforeAll
    static void seedFixture() {
        DbFixture.wipeTestRows();
        wipeAuthFixtureRows();
        long studentId = authService().register(USERNAME, PASSWORD, STUDENT_NO,
                "鉴权生", null, "2024级", EducationLevel.BACHELOR, 2028, null);
        assertTrue(studentId > 0, "注册应返回正的学生 id(前置)");
        userId = DbFixture.queryLong("SELECT id FROM users WHERE username = '" + USERNAME + "'");
        assertTrue(userId > 0, "注册后 users 行存在(前置)");
    }

    @AfterAll
    static void cleanUp() {
        wipeAuthFixtureRows();
        DbFixture.wipeTestRows();
    }

    // ------------------------------------------------------------ AC-01 注册成功 + 登录往返

    @Test
    @Order(1)
    @DisplayName("AC-01 注册成功:角色 STUDENT、状态 ACTIVE、未选专业可注册,登录会话一致")
    void registerThenLoginRoundTrip() {
        assertEquals("STUDENT", DbFixture.queryString(
                        "SELECT role FROM users WHERE username = '" + USERNAME + "'"),
                "注册只创建 STUDENT 角色");
        assertEquals("ACTIVE", DbFixture.queryString(
                        "SELECT status FROM users WHERE username = '" + USERNAME + "'"),
                "新用户默认 ACTIVE");
        assertEquals("鉴权生", DbFixture.queryString(
                        "SELECT real_name FROM users WHERE username = '" + USERNAME + "'"),
                "真实姓名落库一致");

        long studentId = DbFixture.queryLong(
                "SELECT id FROM students WHERE student_no = '" + STUDENT_NO + "'");
        assertTrue(studentId > 0, "学生档案行落库");
        assertEquals(userId, DbFixture.queryLong(
                        "SELECT user_id FROM students WHERE student_no = '" + STUDENT_NO + "'"),
                "档案挂接到注册用户");
        assertEquals("BACHELOR", DbFixture.queryString(
                        "SELECT education_level FROM students WHERE id = " + studentId),
                "学历层次落库一致");
        assertEquals(2028, DbFixture.queryLong(
                        "SELECT graduation_year FROM students WHERE id = " + studentId),
                "毕业年份落库一致");
        assertEquals("NULL_MAJOR", DbFixture.queryString(
                        "SELECT CASE WHEN major_id IS NULL THEN 'NULL_MAJOR' ELSE 'SET' END"
                                + " FROM students WHERE id = " + studentId),
                "未选专业可注册(major_id 为 NULL,AC-02 增补口径)");

        Session session = authService().login(USERNAME, PASSWORD);
        assertEquals(userId, session.userId(), "会话用户 id 一致");
        assertEquals(USERNAME, session.username(), "会话用户名一致");
        assertEquals(Role.STUDENT, session.role(), "会话角色 STUDENT");
        assertEquals("鉴权生", session.realName(), "会话真实姓名一致");
    }

    // ------------------------------------------------------------ AC-03 登录失败口径

    @Test
    @Order(2)
    @DisplayName("AC-03 登录失败:不存在/密码错/null → AUTH-001;登录词首尾空格被裁剪")
    void loginFailureBranches() {
        AuthenticationException wrongPw = assertThrows(AuthenticationException.class,
                () -> authService().login(USERNAME, "Wrong@Pass999"),
                "正确账号 + 错误密码");
        assertEquals("AUTH-001", wrongPw.getErrorCode(), "错误密码 AUTH-001");
        assertTrue(wrongPw.getMessage().contains("账号或密码错误"),
                "AUTH-001 文案: " + wrongPw.getMessage());

        AuthenticationException unknown = assertThrows(AuthenticationException.class,
                () -> authService().login("nobody-user-01", PASSWORD),
                "不存在的账号");
        assertEquals("AUTH-001", unknown.getErrorCode(), "账号不存在 AUTH-001");

        AuthenticationException nullUser = assertThrows(AuthenticationException.class,
                () -> authService().login(null, PASSWORD),
                "null 用户名");
        assertEquals("AUTH-001", nullUser.getErrorCode(), "null 用户名按空串处理 → AUTH-001");

        AuthenticationException nullPass = assertThrows(AuthenticationException.class,
                () -> authService().login(USERNAME, null),
                "null 密码");
        assertEquals("AUTH-001", nullPass.getErrorCode(), "null 密码按空串处理 → AUTH-001");

        Session padded = authService().login("   " + USERNAME + "   ", PASSWORD);
        assertEquals(userId, padded.userId(), "登录词首尾空格被安全裁剪后正常登录");
    }

    // ------------------------------------------------------------ AC-03 禁用账号 + AC-23 复用

    @Test
    @Order(3)
    @DisplayName("禁用账号 → AUTH-002;实际口径密码校验先于状态检查;重新启用后可登录")
    void disabledAccountRejectedThenRestored() {
        DbFixture.setUserStatusRaw(userId, UserStatus.DISABLED);
        AuthenticationException disabled = assertThrows(AuthenticationException.class,
                () -> authService().login(USERNAME, PASSWORD),
                "禁用账号 + 正确密码");
        assertEquals("AUTH-002", disabled.getErrorCode(), "禁用账号 AUTH-002");
        assertTrue(disabled.getMessage().contains("账号被禁用"),
                "AUTH-002 文案: " + disabled.getMessage());

        AuthenticationException disabledWrongPw = assertThrows(AuthenticationException.class,
                () -> authService().login(USERNAME, "Wrong@Pass999"),
                "禁用账号 + 错误密码");
        assertEquals("AUTH-001", disabledWrongPw.getErrorCode(),
                "实际口径:密码校验先于状态检查,禁用 + 错密 → AUTH-001(不向未通过验证者泄露禁用状态)");

        DbFixture.setUserStatusRaw(userId, UserStatus.ACTIVE);
        Session restored = authService().login(USERNAME, PASSWORD);
        assertEquals(userId, restored.userId(), "重新启用后正确口令可登录(AC-23)");
    }

    // ------------------------------------------------------------ ST-06 密码暴力(GAP-02 关闭)

    @Test
    @Order(4)
    @DisplayName("ST-06:连续 5 次错密锁定 5 分钟,锁定期内正确口令 AUTH-006,到期后可登录")
    void fiveWrongAttemptsLockThenUnlockAfterDuration() {
        MutableTestClock clock = new MutableTestClock();
        ConnectionManager m = DbFixture.manager();
        AuthService svc = new AuthService(new UserDao(m), new StudentDao(m),
                new TransactionManager(m), AuthService.DEFAULT_LOCK_DURATION, clock);
        // 第 1-4 次错误:计数累积但未到 5,全部 AUTH-001。
        for (int i = 0; i < 4; i++) {
            AuthenticationException fail = assertThrows(AuthenticationException.class,
                    () -> svc.login(USERNAME, "WrongLoop4x"),
                    "第 " + (i + 1) + " 次错误登录");
            assertEquals("AUTH-001", fail.getErrorCode(), "4 次以内不锁定");
        }
        // 第 5 次错误:本次仍 AUTH-001,锁定自本次起生效。
        AuthenticationException fifth = assertThrows(AuthenticationException.class,
                () -> svc.login(USERNAME, "Wrong@Pass4"), "第 5 次错误登录");
        assertEquals("AUTH-001", fifth.getErrorCode(), "第 5 次仍 AUTH-001(锁定自本次起生效)");
        // 锁定期内:正确口令也拒绝(AUTH-006),文案说明锁定。
        AuthenticationException locked = assertThrows(AuthenticationException.class,
                () -> svc.login(USERNAME, PASSWORD), "锁定期内正确口令登录");
        assertEquals("AUTH-006", locked.getErrorCode(), "锁定期内 AUTH-006");
        assertTrue(locked.getMessage().contains("锁定"), "锁定文案: " + locked.getMessage());
        // 时钟推进 5 分钟(注入 Clock,零真实等待):到期自动解锁,正确口令可登录。
        clock.advance(AuthService.DEFAULT_LOCK_DURATION);
        Session session = svc.login(USERNAME, PASSWORD);
        assertEquals(userId, session.userId(), "五分钟到期后自动解锁,正确口令可登录");
        // 解锁后计数重新累积:再次 5 连错 → 再次进入锁定。
        for (int i = 0; i < 5; i++) {
            String wrongPassword = "Wrong@Pass" + (i + 10);
            AuthenticationException fail = assertThrows(AuthenticationException.class,
                    () -> svc.login(USERNAME, wrongPassword),
                    "解锁后第 " + (i + 1) + " 次错误登录");
            assertEquals("AUTH-001", fail.getErrorCode(), "错误登录均 AUTH-001");
        }
        AuthenticationException relocked = assertThrows(AuthenticationException.class,
                () -> svc.login(USERNAME, PASSWORD), "第二次锁定期内正确口令");
        assertEquals("AUTH-006", relocked.getErrorCode(), "成功登录清零计数后可再次锁定");
    }

    // ------------------------------------------------------------ AC-02 注册校验

    @Test
    @Order(5)
    @DisplayName("AC-02 注册校验:重复用户名/学号、弱密码、格式错、年份越界、学历未选;失败不落库")
    void registerValidationBranches() {
        ValidationException dupUser = assertThrows(ValidationException.class,
                () -> authService().register(USERNAME, PASSWORD, "20248999", "重复甲",
                        null, "2024级", EducationLevel.BACHELOR, 2028, null),
                "重复用户名");
        assertTrue(dupUser.getMessage().contains("用户名已被占用"),
                "重复用户名文案: " + dupUser.getMessage());

        BusinessException dupNo = assertThrows(BusinessException.class,
                () -> authService().register("tauth02", PASSWORD, STUDENT_NO, "重复乙",
                        null, "2024级", EducationLevel.BACHELOR, 2028, null),
                "重复学号");
        assertEquals("BIZ-001", dupNo.getErrorCode(), "重复学号 BIZ-001");
        assertTrue(dupNo.getMessage().contains("该学号已被注册"),
                "BIZ-001 文案: " + dupNo.getMessage());

        ValidationException shortPw = assertThrows(ValidationException.class,
                () -> authService().register("tauth02", "Short@1", "20248999", "短密丙",
                        null, "2024级", EducationLevel.BACHELOR, 2028, null),
                "7 位弱密码");
        assertTrue(shortPw.getMessage().contains("密码长度须为 8-64"),
                "密码长度文案: " + shortPw.getMessage());

        ValidationException badUser = assertThrows(ValidationException.class,
                () -> authService().register("ab!", PASSWORD, "20248999", "格式丁",
                        null, "2024级", EducationLevel.BACHELOR, 2028, null),
                "非法字符用户名");
        assertTrue(badUser.getMessage().contains("用户名须为 3-50"),
                "用户名格式文案: " + badUser.getMessage());

        ValidationException badNo = assertThrows(ValidationException.class,
                () -> authService().register("tauth02", PASSWORD, "2024810X", "学号戊",
                        null, "2024级", EducationLevel.BACHELOR, 2028, null),
                "非数字学号");
        assertTrue(badNo.getMessage().contains("学号须为 6-30 位数字"),
                "学号格式文案: " + badNo.getMessage());

        ValidationException oneCharName = assertThrows(ValidationException.class,
                () -> authService().register("tauth02", PASSWORD, "20248999", "张",
                        null, "2024级", EducationLevel.BACHELOR, 2028, null),
                "单字姓名");
        assertTrue(oneCharName.getMessage().contains("姓名须为 2-50"),
                "姓名长度文案: " + oneCharName.getMessage());

        ValidationException badYear = assertThrows(ValidationException.class,
                () -> authService().register("tauth02", PASSWORD, "20248999", "年份己",
                        null, "2024级", EducationLevel.BACHELOR, 1999, null),
                "毕业年份 1999");
        assertTrue(badYear.getMessage().contains("毕业年份须在 2000-2100"),
                "年份范围文案: " + badYear.getMessage());

        ValidationException noEdu = assertThrows(ValidationException.class,
                () -> authService().register("tauth02", PASSWORD, "20248999", "学历庚",
                        null, "2024级", null, 2028, null),
                "学历未选");
        assertTrue(noEdu.getMessage().contains("请选择学历层次"),
                "学历未选文案: " + noEdu.getMessage());

        assertEquals(0, DbFixture.count("users", "WHERE username = 'tauth02'"),
                "8 种失败均不产生用户行");
        assertEquals(1, DbFixture.count("users", "WHERE username LIKE 'tauth%'"),
                "tauth 前缀用户仍只有基线一个");
        assertEquals(1, DbFixture.count("students s JOIN users u ON s.user_id = u.id",
                        "WHERE u.username LIKE 'tauth%'"),
                "tauth 测试用户的学生档案行数不变(仅基线一个,失败不产生档案行)");
    }

    // ------------------------------------------------------------ trim 口径

    @Test
    @Order(6)
    @DisplayName("姓名首尾空格落库前 trim;登录会话取到 trim 后姓名")
    void nameTrimmedOnPersist() {
        long trimmedStudentId = authService().register("tauth03", PASSWORD, "20248103",
                "   首尾空格生   ", null, "2024级", EducationLevel.BACHELOR, 2028, null);
        assertTrue(trimmedStudentId > 0, "带首尾空格姓名可注册(校验前 trim)");
        assertEquals("首尾空格生", DbFixture.queryString(
                        "SELECT name FROM students WHERE id = " + trimmedStudentId),
                "students.name 落库前 trim");
        assertEquals("首尾空格生", DbFixture.queryString(
                        "SELECT real_name FROM users WHERE username = 'tauth03'"),
                "users.real_name 落库前 trim");
        Session session = authService().login("tauth03", PASSWORD);
        assertEquals("首尾空格生", session.realName(), "登录会话取到 trim 后的姓名");
    }

    // ------------------------------------------------------------ v2.0 P0-1 密码空格口径

    @Test
    @Order(7)
    @DisplayName("v2.0(P0-1)密码空格三路径:注册拒/原样注册登录成/带空格登录拒")
    void passwordSpaceUnificationThreePaths() {
        // 路径 1:注册 " abc12345 " 被校验层拒绝(明确文案),失败不落库。
        ValidationException space = assertThrows(ValidationException.class,
                () -> authService().register("tauth04", " abc12345 ", "20248104", "空格密甲",
                        null, "2024级", EducationLevel.BACHELOR, 2028, null),
                "首尾空格密码注册");
        assertTrue(space.getMessage().contains("空格"),
                "密码空格文案: " + space.getMessage());
        assertEquals(0, DbFixture.count("users", "WHERE username = 'tauth04'"),
                "被拒注册不落库");
        // 路径 2:注册 "abc12345" 后用同一密码登录成功(v1.0 缺陷口径下此类账号不可登录)。
        long studentId = authService().register("tauth04", "abc12345", "20248104",
                "空格密甲", null, "2024级", EducationLevel.BACHELOR, 2028, null);
        assertTrue(studentId > 0, "规范密码注册成功");
        Session session = authService().login("tauth04", "abc12345");
        assertTrue(session.userId() > 0, "注册密码原样登录成功(注册/登录统一不 trim)");
        // 路径 3:登录带首尾空格密码 " abc12345 " → AUTH-001(密码不 trim,与哈希不一致)。
        AuthenticationException padded = assertThrows(AuthenticationException.class,
                () -> authService().login("tauth04", " abc12345 "),
                "带首尾空格的密码登录");
        assertEquals("AUTH-001", padded.getErrorCode(),
                "带空格密码与哈希不一致 → AUTH-001(不再产生不可登录账号)");
    }

    // ------------------------------------------------------------ D-07 大小写变体锁定键

    @Test
    @Order(8)
    @DisplayName("D-07 回归:大小写变体共享失败计数(5 次即锁定,变体不解锁,会话取规范用户名)")
    void caseVariantUsernamesShareLockoutCount() {
        MutableTestClock clock = new MutableTestClock();
        ConnectionManager m = DbFixture.manager();
        AuthService svc = new AuthService(new UserDao(m), new StudentDao(m),
                new TransactionManager(m), AuthService.DEFAULT_LOCK_DURATION, clock);

        // 三种大小写变体轮流输错:ai_ci 下命中同一账号,失败计数按规范用户名共享,
        // 修复前(按原始输入记键)每个变体各 5 次 → 15 次也锁不住。
        String[] variants = {USERNAME, "TAUTH01", "Tauth01"};
        for (int i = 0; i < AuthService.MAX_LOGIN_FAILURES; i++) {
            String variant = variants[i % variants.length];
            String wrongPassword = "Wrong@Case" + i;
            AuthenticationException fail = assertThrows(AuthenticationException.class,
                    () -> svc.login(variant, wrongPassword),
                    "第 " + (i + 1) + " 次(" + variant + ")错误登录");
            assertEquals("AUTH-001", fail.getErrorCode(), "阈值前一律 AUTH-001");
        }
        // 第 5 次失败已锁定:正确口令无论哪种大小写形式都拒绝(AUTH-006)。
        AuthenticationException lockedLower = assertThrows(AuthenticationException.class,
                () -> svc.login(USERNAME, PASSWORD), "锁定期内正确口令(规范形式)");
        assertEquals("AUTH-006", lockedLower.getErrorCode(), "大小写混合计数 → 锁定生效");
        AuthenticationException lockedUpper = assertThrows(AuthenticationException.class,
                () -> svc.login("TAUTH01", PASSWORD), "锁定期内正确口令(全大写变体)");
        assertEquals("AUTH-006", lockedUpper.getErrorCode(), "变体不能绕过/重置锁定");

        // 推进注入的 Clock 5 分钟:到期自动解锁,变体形式登录成功,会话取规范用户名。
        clock.advance(AuthService.DEFAULT_LOCK_DURATION);
        Session restored = svc.login("tAuth01", PASSWORD);
        assertEquals(userId, restored.userId(), "到期解锁后任意大小写变体可正常登录");
        assertEquals(USERNAME, restored.username(), "会话用户名取数据库规范形式");
    }

    // ------------------------------------------------------------ 装配

    /** tauth 用户名不含连字符,不在 wipeTestRows 的 t-% 通配内;本类自清(幂等)。 */
    private static void wipeAuthFixtureRows() {
        DbFixture.manager().withConn(conn -> {
            DbFixture.guard(conn);
            try (var students = conn.prepareStatement(
                    "DELETE FROM students WHERE user_id IN"
                            + " (SELECT id FROM users WHERE username LIKE 'tauth%')")) {
                students.executeUpdate();
            }
            try (var users = conn.prepareStatement(
                    "DELETE FROM users WHERE username LIKE 'tauth%'")) {
                users.executeUpdate();
            }
            return null;
        });
    }

    private static AuthService authService() {
        ConnectionManager m = DbFixture.manager();
        return new AuthService(new UserDao(m), new StudentDao(m), new TransactionManager(m));
    }

    /** 可拨动的测试时钟:锁定/到期只看注入的时钟,确定性推进 5 分钟,不真实等待。 */
    private static final class MutableTestClock extends Clock {
        private Instant now = Instant.parse("2026-12-11T08:00:00Z");

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }
}