package com.dgut.skillmatch.service;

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
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

import java.sql.PreparedStatement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * v2.0 BIZ-007 空画像保护(算法设计 §6.3 步骤 4,集成):
 * - 画像完全为空(无技能、无项目、无实习、无求职偏好)→ generate 抛
 *   BIZ-007「请先完善画像,再生成推荐」,不落 run 行;
 * - 只有技能 → 允许生成;只有项目 → 允许生成;
 * - 新生成的 run 落 algorithm_version = 2.0(v2.0 版本口径,历史 1.0 不动)。
 *
 * <p>夹具用户 t- 前缀,@BeforeAll/@AfterAll 走 DbFixture.wipeTestRows()。
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class RecommendationEmptyProfileTest {

    private static long userEmpty;
    private static long studentEmpty;
    private static long userSkillOnly;
    private static long studentSkillOnly;
    private static long userProjectOnly;
    private static long studentProjectOnly;

    @BeforeAll
    static void seedFixture() {
        DbFixture.wipeTestRows();
        // 完全空画像:只建学生档案,四类画像行一概不插。
        userEmpty = DbFixture.insertTestUser("t-ev7empty", Role.STUDENT, "空画生");
        studentEmpty = DbFixture.insertTestStudent(userEmpty, "20247001", "空画生", true);
        // 只有技能:一条 Java 技能,无项目/实习/偏好。
        userSkillOnly = DbFixture.insertTestUser("t-ev7skill", Role.STUDENT, "唯技生");
        studentSkillOnly = DbFixture.insertTestStudent(userSkillOnly, "20247002", "唯技生", true);
        long javaSkill = DbFixture.queryLong("SELECT id FROM skills WHERE name = 'Java'");
        assertTrue(javaSkill > 0, "种子应含 Java 技能(前置)");
        DbFixture.insertTestStudentSkill(studentSkillOnly, javaSkill, 2);
        // 只有项目:一段完整项目,无技能/实习/偏好。
        userProjectOnly = DbFixture.insertTestUser("t-ev7proj", Role.STUDENT, "唯项生");
        studentProjectOnly = DbFixture.insertTestStudent(userProjectOnly, "20247003", "唯项生", true);
        insertTestProject(studentProjectOnly);
    }

    @AfterAll
    static void cleanUp() {
        DbFixture.wipeTestRows();
    }

    // ------------------------------------------------------------ 四无画像 → BIZ-007

    @Test
    @Order(1)
    @DisplayName("BIZ-007:四无空画像 generate 被拦,错误码与文案明确,不落 run 行")
    void completelyEmptyProfileRejectedWithBiz007() {
        assertEquals(0, DbFixture.count("student_skills", "WHERE student_id = " + studentEmpty),
                "前置:无技能行");
        assertEquals(0, DbFixture.count("student_projects", "WHERE student_id = " + studentEmpty),
                "前置:无项目行");
        assertEquals(0, DbFixture.count("student_experiences",
                        "WHERE student_id = " + studentEmpty), "前置:无实习行");
        assertEquals(0, DbFixture.count("career_preferences",
                        "WHERE student_id = " + studentEmpty), "前置:无偏好行");
        long runsBefore = DbFixture.count("recommendation_runs",
                "WHERE student_id = " + studentEmpty);
        assertEquals(0, runsBefore, "前置:该学生无历史 run 行");

        BusinessException ex = assertThrows(BusinessException.class,
                () -> recommendationService().generate(session(userEmpty, "t-ev7empty"), studentEmpty),
                "四无画像 generate 应抛 BusinessException");
        assertEquals("BIZ-007", ex.getErrorCode(), "错误码 BIZ-007");
        assertTrue(ex.getMessage().contains("请先完善画像"),
                "BIZ-007 文案: " + ex.getMessage());
        assertEquals(0, DbFixture.count("recommendation_runs",
                        "WHERE student_id = " + studentEmpty),
                "被拦生成不产生 run 行");
    }

    // ------------------------------------------------------------ 单维度画像放行

    @Test
    @Order(2)
    @DisplayName("只有技能 → 允许生成;新 run 落 algorithm_version 2.0")
    void skillOnlyProfileGeneratesWithVersion2() {
        RecommendationService.GenerationResult result =
                recommendationService().generate(session(userSkillOnly, "t-ev7skill"),
                        studentSkillOnly, "2.0");
        assertTrue(result.runId() > 0, "只有技能的画像照常生成");
        assertTrue(result.candidateCount() > 0, "种子存在已发布岗位,候选非空");
        assertEquals("2.0", result.algorithmVersion(), "返回记录同样携带 2.0");
        assertEquals("2.0", DbFixture.queryString("SELECT algorithm_version"
                        + " FROM recommendation_runs WHERE id = " + result.runId()),
                "新生成 run 写入 algorithm_version = 2.0");
    }

    @Test
    @Order(3)
    @DisplayName("只有项目 → 允许生成(无技能不拦,四无才拦)")
    void projectOnlyProfileGenerates() {
        RecommendationService.GenerationResult result =
                recommendationService().generate(session(userProjectOnly, "t-ev7proj"),
                        studentProjectOnly, "2.0");
        assertTrue(result.runId() > 0, "只有项目的画像照常生成");
        assertEquals("2.0", DbFixture.queryString("SELECT algorithm_version"
                        + " FROM recommendation_runs WHERE id = " + result.runId()),
                "新 run 同样落 2.0");
    }

    // ------------------------------------------------------------ 装配

    /** 直插一段完整项目(role/techStack/description 全非空)。 */
    private static void insertTestProject(long studentId) {
        DbFixture.manager().withConn(conn -> {
            DbFixture.guard(conn);
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO student_projects (student_id, name, role, tech_stack,"
                            + " description, start_date, end_date)"
                            + " VALUES (?, '练习项目', '后端开发', 'Java,MySQL',"
                            + " '课程综合练习', '2026-03-01', '2026-06-30')")) {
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