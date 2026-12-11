package com.dgut.skillmatch.qa;

import com.dgut.skillmatch.DbFixture;
import com.dgut.skillmatch.config.AppConfig;
import com.dgut.skillmatch.database.ConnectionManager;
import com.dgut.skillmatch.database.TransactionManager;
import com.dgut.skillmatch.exception.BusinessException;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.repository.AuditLogDao;
import com.dgut.skillmatch.repository.CareerPreferenceDao;
import com.dgut.skillmatch.repository.CertificateDao;
import com.dgut.skillmatch.repository.ExperienceDao;
import com.dgut.skillmatch.repository.JobCategoryDao;
import com.dgut.skillmatch.repository.JobDao;
import com.dgut.skillmatch.repository.JobMajorDao;
import com.dgut.skillmatch.repository.JobSkillDao;
import com.dgut.skillmatch.repository.MajorDao;
import com.dgut.skillmatch.repository.MatchResultDao;
import com.dgut.skillmatch.repository.ProjectDao;
import com.dgut.skillmatch.repository.RecommendationRunDao;
import com.dgut.skillmatch.repository.StudentDao;
import com.dgut.skillmatch.repository.StudentSkillDao;
import com.dgut.skillmatch.repository.UserDao;
import com.dgut.skillmatch.service.AccessService;
import com.dgut.skillmatch.service.RecommendationService;
import com.dgut.skillmatch.service.Session;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

import java.sql.PreparedStatement;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P8-A QA 对抗性测试:BIZ-007 边界(四无才拦的单维度口径)+ 版本隔离(历史 1.0 行不动)。
 *
 * <p>实测口径结论(报告用):
 * <ul>
 * <li>BIZ-007 只拦「技能/项目/实习/偏好」四项全无的画像:仅偏好、仅实习均放行;</li>
 * <li>证书不算四维之一:仅证书(其他四项全空)仍被 BIZ-007 拦截,
 *     且拦截时不落 recommendation_runs 行(计数前后一致);</li>
 * <li>版本隔离:本类新生成的 run 全部落 algorithm_version='2.0',
 *     库内既有 algorithm_version='1.0' 的历史行条数在生成前后不变(无 UPDATE);
 *     版本分布只增不改。</li>
 * </ul>
 *
 * <p>夹具用户 t- 前缀(@BeforeAll/@AfterAll 走 DbFixture.wipeTestRows(),
 * 直接 SQL 建用户绕过用户名正则,与仓库夹具口径一致)。
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class P8aBrutalBiz007Test {

    private static long userPreferenceOnly;
    private static long studentPreferenceOnly;
    private static long userCertificatesOnly;
    private static long studentCertificatesOnly;
    private static long userExperiencesOnly;
    private static long studentExperiencesOnly;

    /** @BeforeAll 时库内 algorithm_version='1.0' 的历史行数(生成前后不变)。 */
    private static long legacyVersionRowsBefore;
    /** @BeforeAll 时 recommendation_runs 最大 id(此后新行全部应为 2.0)。 */
    private static long maxRunIdBefore;

    @BeforeAll
    static void seedFixture() {
        DbFixture.wipeTestRows();
        legacyVersionRowsBefore = DbFixture.count(
                "recommendation_runs", "WHERE algorithm_version = '1.0'");
        maxRunIdBefore = DbFixture.queryLong("SELECT MAX(id) FROM recommendation_runs");
        assertTrue(legacyVersionRowsBefore >= 0, "历史 1.0 行数基线可读(前置)");
        long backendCategoryId = DbFixture.queryLong(
                "SELECT id FROM job_categories WHERE name = '后端开发'");
        assertTrue(backendCategoryId > 0, "种子应含「后端开发」类别(前置)");

        // 仅偏好:用户+学生档案+一条求职偏好,无技能/项目/实习/证书。
        userPreferenceOnly = DbFixture.insertTestUser("t-p8apref", Role.STUDENT, "唯偏生");
        studentPreferenceOnly = DbFixture.insertTestStudent(
                userPreferenceOnly, "20999001", "唯偏生", true);
        insertTestPreference(studentPreferenceOnly, backendCategoryId);
        // 仅证书:用户+学生档案+一张证书,四项画像全空。
        userCertificatesOnly = DbFixture.insertTestUser("t-p8acert", Role.STUDENT, "唯证生");
        studentCertificatesOnly = DbFixture.insertTestStudent(
                userCertificatesOnly, "20999002", "唯证生", true);
        insertTestCertificate(studentCertificatesOnly);
        // 仅实习:用户+学生档案+一段实习,无技能/项目/偏好/证书。
        userExperiencesOnly = DbFixture.insertTestUser("t-p8aexp", Role.STUDENT, "唯实生");
        studentExperiencesOnly = DbFixture.insertTestStudent(
                userExperiencesOnly, "20999003", "唯实生", true);
        insertTestExperience(studentExperiencesOnly);
    }

    @AfterAll
    static void cleanUp() {
        DbFixture.wipeTestRows();
    }

    // ------------------------------------------------------------ BIZ-007:证书不算维度

    @Test
    @Order(1)
    @DisplayName("BIZ-007:仅证书(技能/项目/实习/偏好全空)→ 仍被拦截,不落 run 行(证书不算四维)")
    void certificatesOnlyProfileStillBlocked() {
        // 前置核对:四项画像全空、恰一张证书。
        assertEquals(0, DbFixture.count("student_skills",
                "WHERE student_id = " + studentCertificatesOnly), "无技能(前置)");
        assertEquals(0, DbFixture.count("student_projects",
                "WHERE student_id = " + studentCertificatesOnly), "无项目(前置)");
        assertEquals(0, DbFixture.count("student_experiences",
                "WHERE student_id = " + studentCertificatesOnly), "无实习(前置)");
        assertEquals(0, DbFixture.count("career_preferences",
                "WHERE student_id = " + studentCertificatesOnly), "无偏好(前置)");
        assertEquals(1, DbFixture.count("student_certificates",
                "WHERE student_id = " + studentCertificatesOnly), "恰 1 张证书(前置)");
        long runsBefore = DbFixture.count("recommendation_runs",
                "WHERE student_id = " + studentCertificatesOnly);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> recommendationService().generate(
                        session(userCertificatesOnly, "t-p8acert"), studentCertificatesOnly),
                "仅证书画像 generate 应被 BIZ-007 拦截");
        assertEquals("BIZ-007", ex.getErrorCode(), "错误码 BIZ-007(证书不算四维)");
        assertTrue(ex.getMessage().contains("请先完善画像"), "文案: " + ex.getMessage());
        assertEquals(runsBefore, DbFixture.count("recommendation_runs",
                        "WHERE student_id = " + studentCertificatesOnly),
                "拦截不落 recommendation_runs 行");
    }

    // ------------------------------------------------------------ BIZ-007:单维度放行

    @Test
    @Order(2)
    @DisplayName("BIZ-007:仅偏好(无技能/项目/实习)→ 放行生成,新 run 落 2.0(四无才拦)")
    void preferenceOnlyProfileGeneratesWithVersion2() {
        RecommendationService.GenerationResult result = assertDoesNotThrow(
                () -> recommendationService().generate(
                        session(userPreferenceOnly, "t-p8apref"), studentPreferenceOnly, "2.0"),
                "仅偏好的画像应放行生成(四无才拦)");
        assertTrue(result.runId() > 0, "run 行已落库");
        assertEquals("2.0", result.algorithmVersion(), "返回值携带 2.0");
        assertEquals("2.0", DbFixture.queryString("SELECT algorithm_version"
                        + " FROM recommendation_runs WHERE id = " + result.runId()),
                "DB 行 algorithm_version = 2.0");
    }

    @Test
    @Order(3)
    @DisplayName("BIZ-007:仅实习(无技能/项目/偏好)→ 放行生成,run 落 2.0")
    void experiencesOnlyProfileGenerates() {
        RecommendationService.GenerationResult result = assertDoesNotThrow(
                () -> recommendationService().generate(
                        session(userExperiencesOnly, "t-p8aexp"), studentExperiencesOnly, "2.0"),
                "仅实习的画像应放行生成");
        assertTrue(result.runId() > 0, "run 行已落库");
        assertEquals("2.0", DbFixture.queryString("SELECT algorithm_version"
                        + " FROM recommendation_runs WHERE id = " + result.runId()),
                "新 run 落 algorithm_version = 2.0");
    }

    // ------------------------------------------------------------ 版本隔离:1.0 历史行不动

    @Test
    @Order(4)
    @DisplayName("版本隔离:生成后 1.0 历史行数不变;本类显式 2.0 的新 run 全部 2.0")
    void legacyVersionOneRowsUntouchedAndAllNewRunsAre2() {
        long legacyAfter = DbFixture.count(
                "recommendation_runs", "WHERE algorithm_version = '1.0'");
        assertEquals(legacyVersionRowsBefore, legacyAfter,
                "1.0 历史行条数不变(" + legacyVersionRowsBefore + " → " + legacyAfter + ",无 UPDATE)");
        // 本类显式指定 2.0 的两次生成之后,新增 run 无一例外都是 2.0
        // (默认版本由配置决定,这里只看本类这两名学生的显式版本运行)。
        String scope = " AND student_id IN (" + studentPreferenceOnly + ","
                + studentExperiencesOnly + ")";
        assertEquals(0, DbFixture.queryLong("SELECT COUNT(*) FROM recommendation_runs"
                + " WHERE id > " + maxRunIdBefore + " AND algorithm_version <> '2.0'" + scope),
                "基线 id " + maxRunIdBefore + " 之后本类新 run 全部 2.0");
        // 本类至少生成了 2 个 run(仅偏好/仅实习),都应为 2.0。
        assertTrue(DbFixture.queryLong("SELECT COUNT(*) FROM recommendation_runs"
                + " WHERE id > " + maxRunIdBefore + " AND algorithm_version = '2.0'" + scope) >= 2,
                "基线之后至少有本类的 2 个新 run 且都是 2.0");
    }

    // ------------------------------------------------------------ 直插助手(守门)

    private static void insertTestPreference(long studentId, long categoryId) {
        DbFixture.manager().withConn(conn -> {
            DbFixture.guard(conn);
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO career_preferences (student_id, preferred_category_id,"
                            + " preferred_city, salary_min, salary_max)"
                            + " VALUES (?, ?, '东莞', 4000, 6000)")) {
                ps.setLong(1, studentId);
                ps.setLong(2, categoryId);
                ps.executeUpdate();
            }
            return null;
        });
    }

    private static void insertTestCertificate(long studentId) {
        DbFixture.manager().withConn(conn -> {
            DbFixture.guard(conn);
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO student_certificates (student_id, name, issuer,"
                            + " obtained_date, score) VALUES (?, '软考程序员',"
                            + " '工业和信息化部', '2025-11-15', '合格')")) {
                ps.setLong(1, studentId);
                ps.executeUpdate();
            }
            return null;
        });
    }

    private static void insertTestExperience(long studentId) {
        DbFixture.manager().withConn(conn -> {
            DbFixture.guard(conn);
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO student_experiences (student_id, company, position,"
                            + " start_date, end_date, description) VALUES (?, '星图科技',"
                            + " '后端实习生', '2026-07-01', '2026-09-30', '课程实习')")) {
                ps.setLong(1, studentId);
                ps.executeUpdate();
            }
            return null;
        });
    }

    private static Session session(long userId, String username) {
        return new Session(userId, username, Role.STUDENT, "夹具生");
    }

    private static RecommendationService recommendationService() {
        ConnectionManager m = DbFixture.manager();
        return new RecommendationService(new AccessService(new UserDao(m), new StudentDao(m)),
                new TransactionManager(m), AppConfig.load(), new StudentDao(m), new MajorDao(m),
                new StudentSkillDao(m), new ProjectDao(m), new ExperienceDao(m),
                new CertificateDao(m), new CareerPreferenceDao(m), new JobDao(m),
                new JobSkillDao(m), new JobMajorDao(m), new JobCategoryDao(m),
                new RecommendationRunDao(m), new MatchResultDao(m), new AuditLogDao(m));
    }
}