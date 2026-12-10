package com.dgut.skillmatch.qa;

import com.dgut.skillmatch.DbFixture;
import com.dgut.skillmatch.database.ConnectionManager;
import com.dgut.skillmatch.database.TransactionManager;
import com.dgut.skillmatch.exception.AuthenticationException;
import com.dgut.skillmatch.exception.ValidationException;
import com.dgut.skillmatch.model.AuthUser;
import com.dgut.skillmatch.model.EducationLevel;
import com.dgut.skillmatch.model.EducationRequirement;
import com.dgut.skillmatch.model.EmploymentType;
import com.dgut.skillmatch.model.Job;
import com.dgut.skillmatch.model.JobMajor;
import com.dgut.skillmatch.model.JobSkill;
import com.dgut.skillmatch.model.JobStatus;
import com.dgut.skillmatch.model.RequirementType;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.model.WorkMode;
import com.dgut.skillmatch.repository.AuditLogDao;
import com.dgut.skillmatch.repository.CareerPreferenceDao;
import com.dgut.skillmatch.repository.CertificateDao;
import com.dgut.skillmatch.repository.ExperienceDao;
import com.dgut.skillmatch.repository.JobCategoryDao;
import com.dgut.skillmatch.repository.JobDao;
import com.dgut.skillmatch.repository.JobMajorDao;
import com.dgut.skillmatch.repository.JobSkillDao;
import com.dgut.skillmatch.repository.MajorDao;
import com.dgut.skillmatch.repository.ProjectDao;
import com.dgut.skillmatch.repository.SkillDao;
import com.dgut.skillmatch.repository.StudentDao;
import com.dgut.skillmatch.repository.StudentSkillDao;
import com.dgut.skillmatch.repository.UserDao;
import com.dgut.skillmatch.service.AccessService;
import com.dgut.skillmatch.service.AuthService;
import com.dgut.skillmatch.service.JobService;
import com.dgut.skillmatch.service.Session;
import com.dgut.skillmatch.service.StudentService;
import com.dgut.skillmatch.util.ValidationUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P8-B QA 对抗验收补充用例(P8bQa):锁定语义补全 / 并发窗口 / 全角复杂度边界 /
 * 注册路径长度口径 / updateJob 前置校验无残留。
 *
 * <p>相对开发自测(P8bFkAndLengthValidationTest / AuthServiceCoverageTest)的补差:
 * <ul>
 * <li>锁定:多用户隔离(锁 Alice 不伤 Bob)、成功登录清零(4 失败→成功→4 失败仍未锁)、
 *     锁定期文案含次数、锁定期中途推进仍拒、5 分钟整点到期解锁——单实例可注入 Clock;</li>
 * <li>并发窗口(本类核心):6 次失败中有 2 次「先过 checkLocked、后落 onFailure」的并发
 *     交错时,第 6 次失败不得清掉第 5 次落下的活跃锁(ConcurrentHashMap.compute 语义),
 *     用 GatedUserDao + CyclicBarrier 构造确定性交错——正确口令必须仍 AUTH-006;</li>
 * <li>复杂度:全角字母/全角数字(长度 8)按「复杂度不足」拒(判定是 ASCII [A-Za-z]/[0-9],
 *     非 Character.isLetter 口径),全角短串按「长度」拒;NBSP 中置口径(P8-A)不回退;</li>
 * <li>注册路径长度口径:上界年级 + 尾随空格(trim 后恰好 20)/上界简介 + 尾随空格,
 *     requireMaxLength 按 trim 后长度放行——落库值须与校验口径一致
 *     (trim 后落库,不原样 21/1001 字符撞 VARCHAR(20)/破坏 ≤1000);</li>
 * <li>FK:updateJob 同样被 validateJob 覆盖——幻影技能 VAL 拒且库内无残留,
 *     真技能 updateJob 正常生效。</li>
 * </ul>
 *
 * <p>夹具用户 tp8bq 前缀(无连字符,不在 wipeTestRows 的 t-% 通配内),
 * @BeforeAll/@AfterAll 自清 tp8bq 行(含岗位行)再走 DbFixture.wipeTestRows()。
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class P8bQaLockoutComplexityFkTest {

    private static final String ALICE = "tp8bqa01";
    private static final String BOB = "tp8bqb01";
    private static final String PASSWORD = "Demo@Pass123";
    private static long aliceUser;
    private static long bobUser;
    private static long adminUser;
    private static long categoryId;
    private static long javaSkill;
    private static long majorId;

    @BeforeAll
    static void seedFixture() {
        DbFixture.wipeTestRows();
        wipeTp8bqRows();
        ConnectionManager m = DbFixture.manager();
        AuthService svc = new AuthService(new UserDao(m), new StudentDao(m),
                new TransactionManager(m));
        svc.register(ALICE, PASSWORD, "20248301", "锁定生甲", null,
                "2024级", EducationLevel.BACHELOR, 2028, null);
        svc.register(BOB, PASSWORD, "20248302", "锁定生乙", null,
                "2024级", EducationLevel.BACHELOR, 2028, null);
        aliceUser = DbFixture.queryLong(
                "SELECT id FROM users WHERE username = '" + ALICE + "'");
        bobUser = DbFixture.queryLong(
                "SELECT id FROM users WHERE username = '" + BOB + "'");
        assertTrue(aliceUser > 0 && bobUser > 0, "锁定夹具两用户注册落库(前置)");
        adminUser = DbFixture.insertTestUser("tp8bqadm", Role.ADMIN, "P8BQA管理员");
        categoryId = DbFixture.queryLong(
                "SELECT id FROM job_categories WHERE name = '后端开发'");
        javaSkill = DbFixture.queryLong("SELECT id FROM skills WHERE name = 'Java'");
        majorId = DbFixture.queryLong("SELECT id FROM majors WHERE name = '软件工程'");
        assertTrue(categoryId > 0 && javaSkill > 0 && majorId > 0,
                "种子应含 后端开发 / Java / 软件工程(前置)");
    }

    @AfterAll
    static void cleanUp() {
        wipeTp8bqRows();
        DbFixture.wipeTestRows();
    }

    // ------------------------------------------------------------ 锁定:成功清零 / 多用户隔离 / 文案 / 到期

    @Test
    @Order(1)
    @DisplayName("锁定语义:成功登录清零、多用户隔离、锁定期文案含次数、到期整点解锁")
    void lockoutResetOnSuccessPerUserIsolationAndExpiry() {
        MutableTestClock clock = new MutableTestClock();
        ConnectionManager m = DbFixture.manager();
        AuthService svc = new AuthService(new UserDao(m), new StudentDao(m),
                new TransactionManager(m), AuthService.DEFAULT_LOCK_DURATION, clock);

        // 成功清零:4 连错 → 成功登录清零 → 再 4 连错仍未锁(计数被清,从头累积)。
        for (int i = 0; i < 4; i++) {
            AuthenticationException fail = assertThrows(AuthenticationException.class,
                    () -> svc.login(ALICE, "WrongLoop4x"), "4 连错第 " + (i + 1) + " 次");
            assertEquals("AUTH-001", fail.getErrorCode());
        }
        assertEquals(aliceUser, svc.login(ALICE, PASSWORD).userId(),
                "4 次失败后成功登录:计数清零");
        for (int i = 0; i < 4; i++) {
            AuthenticationException fail = assertThrows(AuthenticationException.class,
                    () -> svc.login(ALICE, "WrongLoop5x"), "清零后再 4 连错第 " + (i + 1) + " 次");
            assertEquals("AUTH-001", fail.getErrorCode());
        }
        assertEquals(aliceUser, svc.login(ALICE, PASSWORD).userId(),
                "成功登录已清零:再 4 次失败未到阈值,仍可登录");

        // 5 连错锁定:第 5 次仍 AUTH-001,锁自第 5 次落锁时刻起算。
        for (int i = 0; i < 5; i++) {
            AuthenticationException fail = assertThrows(AuthenticationException.class,
                    () -> svc.login(ALICE, "WrongSix6x"), "第 5 轮连错第 " + (i + 1) + " 次");
            assertEquals("AUTH-001", fail.getErrorCode(), "第 5 次失败本身仍 AUTH-001");
        }
        // 锁定期内:正确口令也拒(AUTH-006),文案含锁定次数。
        AuthenticationException locked = assertThrows(AuthenticationException.class,
                () -> svc.login(ALICE, PASSWORD), "锁定期内正确口令登录");
        assertEquals("AUTH-006", locked.getErrorCode(), "锁定期内 AUTH-006");
        assertTrue(locked.getMessage().contains("临时锁定"),
                "锁定文案: " + locked.getMessage());
        assertTrue(locked.getMessage().contains(String.valueOf(AuthService.MAX_LOGIN_FAILURES)),
                "锁定文案含失败次数: " + locked.getMessage());

        // 多用户隔离:锁 Alice 期间 Bob 不受影响(正确口令照常登)。
        assertEquals(bobUser, svc.login(BOB, PASSWORD).userId(),
                "Alice 锁定期内 Bob 正确口令可登");
        for (int i = 0; i < 2; i++) {
            assertThrows(AuthenticationException.class,
                    () -> svc.login(BOB, "WrongBob2x"), "Bob 自己错 2 次");
        }
        assertEquals(bobUser, svc.login(BOB, PASSWORD).userId(),
                "Bob 2 次失败后正确口令仍可登(计数独立,远未到 5)");

        // 锁定期中途(推进 2 分钟 < 5 分钟)仍 AUTH-006。
        clock.advance(Duration.ofMinutes(2));
        AuthenticationException midLock = assertThrows(AuthenticationException.class,
                () -> svc.login(ALICE, PASSWORD), "锁定 2 分钟时(未满 5 分钟)正确口令");
        assertEquals("AUTH-006", midLock.getErrorCode(), "期内推进时钟仍锁定");

        // 满 5 分钟(8:00 起锁,8:02+5min=8:07 > 08:05)到期自动解锁。
        clock.advance(AuthService.DEFAULT_LOCK_DURATION);
        assertEquals(aliceUser, svc.login(ALICE, PASSWORD).userId(),
                "锁定满 5 分钟自动解锁,正确口令可登");
    }

    // ------------------------------------------------------------ 锁定:并发窗口不清锁(核心对抗用例)

    @Test
    @Order(2)
    @DisplayName("并发窗口:checkLocked 通过后落锁的第 6 次失败不得清掉活跃锁(AUTH-006 仍拒)")
    void concurrentFailureMustNotClearActiveLock() {
        MutableTestClock clock = new MutableTestClock();
        ConnectionManager m = DbFixture.manager();
        AtomicBoolean armed = new AtomicBoolean(false);
        CyclicBarrier gate = new CyclicBarrier(2);
        GatedUserDao gated = new GatedUserDao(m, gate, armed);
        AuthService svc = new AuthService(gated, new StudentDao(m),
                new TransactionManager(m), AuthService.DEFAULT_LOCK_DURATION, clock);

        // 前置:4 连错(门未武装,DAO 直通),计数累积到 4。
        for (int i = 0; i < 4; i++) {
            AuthenticationException fail = assertThrows(AuthenticationException.class,
                    () -> svc.login(ALICE, "WrongPre4x"), "并发前置第 " + (i + 1) + " 错");
            assertEquals("AUTH-001", fail.getErrorCode());
        }
        // 两线程并发错密:都在 checkLocked 通过之后(进入 DAO 查询)才由 barrier 放行,
        // 制造「第 5 次失败落锁之前,第 6 次失败已通过 checkLocked」的确定性交错。
        armed.set(true);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            java.util.concurrent.Future<Throwable> first = pool.submit(
                    () -> loginQuietly(svc, ALICE, "WrongRaceA1x"));
            java.util.concurrent.Future<Throwable> second = pool.submit(
                    () -> loginQuietly(svc, ALICE, "WrongRaceB2x"));
            Throwable t1 = first.get(60, TimeUnit.SECONDS);
            Throwable t2 = second.get(60, TimeUnit.SECONDS);
            assertTrue(t1 instanceof AuthenticationException
                            && "AUTH-001".equals(((AuthenticationException) t1).getErrorCode()),
                    "并发失败线程 1 应 AUTH-001(实际: " + t1 + ")");
            assertTrue(t2 instanceof AuthenticationException
                            && "AUTH-001".equals(((AuthenticationException) t2).getErrorCode()),
                    "并发失败线程 2 应 AUTH-001(实际: " + t2 + ")");
        } catch (Exception e) {
            throw new IllegalStateException("并发登录任务异常: " + e.getMessage(), e);
        } finally {
            armed.set(false);
            pool.shutdownNow();
        }
        // 6 次失败(4 前置 + 2 并发)≥ 5:活跃锁必须仍然存在——正确口令仍 AUTH-006。
        // 修复前口径:第 6 次(并发)失败看到锁定条目被重置为「0+1」计数条目,
        // 活跃锁被清,正确口令立即可登(锁定形同虚设)——本断言即红。
        AuthenticationException still = assertThrows(AuthenticationException.class,
                () -> svc.login(ALICE, PASSWORD), "6 次失败后正确口令(并发不清锁)");
        assertEquals("AUTH-006", still.getErrorCode(),
                "并发窗口内的第 6 次失败不得清锁:锁定期内正确口令仍拒");
    }

    // ------------------------------------------------------------ 复杂度:全角边界(ASCII 口径)

    @Test
    @Order(3)
    @DisplayName("全角字母/数字按「复杂度不足」拒(判定为 ASCII [A-Za-z]/[0-9] 口径);NBSP 中置不回退")
    void fullWidthPasswordComplexityBoundaries() {
        // 全角字母+全角数字,恰好 8 字:长度与首尾空格规则都过 → 复杂度拒绝
        //("ａ"=U+FF41、"1"=U+FF11:均非 [A-Za-z] 也非 [0-9])。
        ValidationException fwLetters = assertThrows(ValidationException.class,
                () -> ValidationUtils.requirePassword("ａｂｃ１２３４５"),
                "全角字母+全角数字 8 字符应被拒绝");
        assertTrue(fwLetters.getMessage().contains("字母"),
                "全角字母串报复杂度文案: " + fwLetters.getMessage());
        // 纯全角数字 8 字:HAS_LETTER 不满足 → 复杂度拒绝。
        ValidationException fwDigits = assertThrows(ValidationException.class,
                () -> ValidationUtils.requirePassword("１２３４５６７８"),
                "8 个全角数字应被拒绝");
        assertTrue(fwDigits.getMessage().contains("字母"),
                "8 个全角数字报复杂度文案: " + fwDigits.getMessage());
        // 全角短串(3 字符):长度规则先行。
        ValidationException fwShort = assertThrows(ValidationException.class,
                () -> ValidationUtils.requirePassword("１２３"),
                "全角数字短串应被拒绝");
        assertTrue(fwShort.getMessage().contains("8-64"),
                "全角短串报长度文案: " + fwShort.getMessage());
        // ASCII 纯数字 / 纯字母(9 字符):复杂度拒绝。
        ValidationException digitsOnly = assertThrows(ValidationException.class,
                () -> ValidationUtils.requirePassword("12345678"),
                "纯数字密码应被拒绝");
        assertTrue(digitsOnly.getMessage().contains("字母"),
                "纯数字报复杂度: " + digitsOnly.getMessage());
        ValidationException lettersOnly = assertThrows(ValidationException.class,
                () -> ValidationUtils.requirePassword("abcdefgh"),
                "纯字母密码应被拒绝");
        assertTrue(lettersOnly.getMessage().contains("字母"),
                "9 位纯字母报复杂度: " + lettersOnly.getMessage());
        // ASCII 口径的合规面:半角字母+半角数字齐备 → 放行(含混合全角字符)。
        assertDoesNotThrow(() -> ValidationUtils.requirePassword("abc12345"),
                "半角字母+数字合规密码应放行");
        assertDoesNotThrow(() -> ValidationUtils.requirePassword("ａbc12345"),
                "全角字母混半角字母数字仍合规(HAS_LETTER/HAS_DIGIT 各自命中 ASCII 部分)");
        // NBSP 中置不回退(P8-A 口径:trim 只剥 ≤ U+0020,内部 NBSP 合法)。
        assertDoesNotThrow(() -> ValidationUtils.requirePassword("abc 1234"),
                "NBSP 中置密码仍应通过");
    }

    // ------------------------------------------------------------ 注册路径长度口径:落库与校验一致

    @Test
    @Order(4)
    @DisplayName("注册边界+尾随空格:落库值与 trim 口径一致(不原样 21/1001 字符撞 VARCHAR(20))")
    void registerGradeBioTrailingSpacePersistedTrimmed() {
        int gradeMax = ValidationUtils.GRADE_MAX_LENGTH;
        int bioMax = ValidationUtils.BIO_MAX_LENGTH;
        String paddedGrade = "级".repeat(gradeMax) + " ";
        String paddedBio = "简".repeat(bioMax) + " ";
        assertTrue(paddedGrade.length() == gradeMax + 1
                        && paddedBio.length() == bioMax + 1,
                "构造前提:原始长度均为上界+1,trim 后恰在上界(前置)");

        // requireMaxLength 按 trim 后长度放行 → 注册应成功落库(不撞 VARCHAR(20) 也不落 1001 字)。
        long sid = authService().register("tp8bqpad", PASSWORD, "20248401",
                "边界空格生", null, paddedGrade, EducationLevel.BACHELOR, 2028, paddedBio);
        assertTrue(sid > 0, "trim 后恰在上界(20/1000)的年级/简介应可注册");
        assertEquals("级".repeat(gradeMax), DbFixture.queryString(
                        "SELECT grade FROM students WHERE id = " + sid),
                "注册路径年级按 trim 后落库(20 字,与校验口径一致)");
        assertEquals("简".repeat(bioMax), DbFixture.queryString(
                        "SELECT bio FROM students WHERE id = " + sid),
                "注册路径简介按 trim 后落库(≤1000,不破坏上界口径)");

        // 对照:本人改档路径同一份边界+尾随空格输入,同样 trim 口径(既有行为回归)。
        long padUser = DbFixture.queryLong(
                "SELECT id FROM users WHERE username = 'tp8bqpad'");
        Session padSession = new Session(padUser, "tp8bqpad", Role.STUDENT, "边界空格生");
        studentService().updateOwnProfile(padSession, "边界空格生", null,
                paddedGrade, EducationLevel.BACHELOR, 2028, paddedBio);
        assertEquals("级".repeat(gradeMax), DbFixture.queryString(
                        "SELECT grade FROM students WHERE id = " + sid),
                "本人改档路径年级同样 trim 后落库");
        assertEquals("简".repeat(bioMax), DbFixture.queryString(
                        "SELECT bio FROM students WHERE id = " + sid),
                "本人改档路径简介同样 trim 后落库");
    }

    // ------------------------------------------------------------ FK:updateJob 前置校验无残留

    @Test
    @Order(5)
    @DisplayName("updateJob 幻影技能:VAL 拒且库内无污染;真技能 update 正常生效")
    void updateJobValidatesSkillAndLeavesNoResidue() {
        JobService jobSvc = jobService();
        long jobId = jobSvc.createJob(adminSession(),
                draftJob("tp8bq 前置岗位", categoryId), List.of(jobSkill(javaSkill)),
                List.of(jobMajor(majorId)));
        assertTrue(jobId > 0, "正路径建 DRAFT 岗位(前置)");

        // updateJob 传幻影技能 → validateJob 前置校验拒(明确 VAL 文案)。
        ValidationException phantom = assertThrows(ValidationException.class,
                () -> jobSvc.updateJob(adminSession(), jobId,
                        draftJob("tp8bq 想改成这样", categoryId),
                        List.of(jobSkill(999_999L)), List.of(jobMajor(majorId))),
                "updateJob 幻影技能应被拒绝");
        assertTrue(phantom.getMessage().contains("技能不存在"),
                "updateJob VAL 文案: " + phantom.getMessage());
        // 库内无污染:岗位标题/状态原样,技能行不被替换。
        assertEquals("tp8bq 前置岗位", DbFixture.queryString(
                        "SELECT title FROM jobs WHERE id = " + jobId),
                "失败更新不改写岗位标题");
        assertEquals("DRAFT", DbFixture.queryString(
                        "SELECT status FROM jobs WHERE id = " + jobId),
                "失败更新不改写岗位状态");
        assertEquals(javaSkill, DbFixture.queryLong(
                        "SELECT skill_id FROM job_skills WHERE job_id = " + jobId),
                "失败更新不替换岗位技能行");

        // 正路径 updateJob:真技能 → 生效。
        jobSvc.updateJob(adminSession(), jobId,
                draftJob("tp8bq 真技能改档", categoryId),
                List.of(jobSkill(javaSkill)), List.of(jobMajor(majorId)));
        assertEquals("tp8bq 真技能改档", DbFixture.queryString(
                        "SELECT title FROM jobs WHERE id = " + jobId),
                "真技能 updateJob 正常生效");
    }

    // ------------------------------------------------------------ 装配与清理

    /** 静默执行一次登录,返回抛出的异常(未抛返回 null)——并发线程内不可用 assertThrows。 */
    private static Throwable loginQuietly(AuthService svc, String username, String password) {
        try {
            svc.login(username, password);
            return null;
        } catch (Throwable t) {
            return t;
        }
    }

    private static Job draftJob(String title, long categoryId) {
        return new Job(0L, title, categoryId, "P8BQA科技", "广州", 3_000, 5_000,
                EducationRequirement.BACHELOR, 2026, 2028,
                "P8BQA 岗位描述", "P8BQA 职责描述",
                EmploymentType.INTERNSHIP, WorkMode.ONSITE, JobStatus.DRAFT, null, null);
    }

    private static JobSkill jobSkill(long skillId) {
        return new JobSkill(0L, skillId, "Java", RequirementType.REQUIRED, 3,
                new BigDecimal("1.5"));
    }

    private static JobMajor jobMajor(long majorId) {
        return new JobMajor(0L, majorId, "软件工程", "计算机类", RequirementType.REQUIRED);
    }

    private static Session adminSession() {
        return new Session(adminUser, "tp8bqadm", Role.ADMIN, "P8BQA管理员");
    }

    private static AuthService authService() {
        ConnectionManager m = DbFixture.manager();
        return new AuthService(new UserDao(m), new StudentDao(m), new TransactionManager(m));
    }

    private static StudentService studentService() {
        ConnectionManager m = DbFixture.manager();
        return new StudentService(new AccessService(new UserDao(m), new StudentDao(m)),
                new TransactionManager(m), new StudentDao(m), new MajorDao(m),
                new StudentSkillDao(m), new SkillDao(m), new ProjectDao(m),
                new ExperienceDao(m), new CertificateDao(m), new CareerPreferenceDao(m),
                new JobCategoryDao(m), new AuditLogDao(m));
    }

    private static JobService jobService() {
        ConnectionManager m = DbFixture.manager();
        return new JobService(new AccessService(new UserDao(m), new StudentDao(m)),
                new TransactionManager(m), new JobDao(m), new JobSkillDao(m),
                new JobMajorDao(m), new JobCategoryDao(m), new SkillDao(m),
                new AuditLogDao(m));
    }

    /** 自清 tp8bq 前缀行(幂等):先画像关联行、再学生/用户行;岗位按 title 前缀清。 */
    private static void wipeTp8bqRows() {
        DbFixture.manager().withConn(conn -> {
            DbFixture.guard(conn);
            try (var st = conn.createStatement()) {
                st.execute("DELETE FROM jobs WHERE title LIKE 'tp8bq%'");
                st.execute("DELETE FROM match_results WHERE student_id IN"
                        + " (SELECT s.id FROM students s JOIN users u ON s.user_id = u.id"
                        + "  WHERE u.username LIKE 'tp8bq%')");
                st.execute("DELETE FROM recommendation_runs WHERE student_id IN"
                        + " (SELECT s.id FROM students s JOIN users u ON s.user_id = u.id"
                        + "  WHERE u.username LIKE 'tp8bq%')");
                st.execute("DELETE FROM career_preferences WHERE student_id IN"
                        + " (SELECT s.id FROM students s JOIN users u ON s.user_id = u.id"
                        + "  WHERE u.username LIKE 'tp8bq%')");
                st.execute("DELETE FROM student_certificates WHERE student_id IN"
                        + " (SELECT s.id FROM students s JOIN users u ON s.user_id = u.id"
                        + "  WHERE u.username LIKE 'tp8bq%')");
                st.execute("DELETE FROM student_experiences WHERE student_id IN"
                        + " (SELECT s.id FROM students s JOIN users u ON s.user_id = u.id"
                        + "  WHERE u.username LIKE 'tp8bq%')");
                st.execute("DELETE FROM student_projects WHERE student_id IN"
                        + " (SELECT s.id FROM students s JOIN users u ON s.user_id = u.id"
                        + "  WHERE u.username LIKE 'tp8bq%')");
                st.execute("DELETE FROM student_skills WHERE student_id IN"
                        + " (SELECT s.id FROM students s JOIN users u ON s.user_id = u.id"
                        + "  WHERE u.username LIKE 'tp8bq%')");
                st.execute("DELETE FROM students WHERE user_id IN"
                        + " (SELECT id FROM users WHERE username LIKE 'tp8bq%')");
                st.execute("DELETE FROM users WHERE username LIKE 'tp8bq%'");
            }
            return null;
        });
    }

    // ------------------------------------------------------------ 测试基础设施

    /** 可拨动的测试时钟(与 AuthServiceCoverageTest 同手法,零真实等待)。 */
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

    /**
     * 门控 UserDao:armed 时 findAuthByUsername 在 CyclicBarrier 上等齐两线程
     * ——两者都已通过 checkLocked(锁检查)但都未到 onFailure(落锁/计数),
     * 由屏障统一放行,制造确定性的「落锁前第 6 次失败已通过锁检查」交错窗口。
     */
    private static final class GatedUserDao extends UserDao {
        private final CyclicBarrier gate;
        private final AtomicBoolean armed;

        GatedUserDao(ConnectionManager manager, CyclicBarrier gate, AtomicBoolean armed) {
            super(manager);
            this.gate = gate;
            this.armed = armed;
        }

        @Override
        public Optional<AuthUser> findAuthByUsername(String username) {
            if (armed.get()) {
                try {
                    gate.await(30, TimeUnit.SECONDS);
                } catch (Exception e) {
                    throw new IllegalStateException("门控等待失败: " + e.getMessage(), e);
                }
            }
            return super.findAuthByUsername(username);
        }
    }
}