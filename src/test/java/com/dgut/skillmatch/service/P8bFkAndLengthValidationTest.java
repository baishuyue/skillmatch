package com.dgut.skillmatch.service;

import com.dgut.skillmatch.DbFixture;
import com.dgut.skillmatch.database.ConnectionManager;
import com.dgut.skillmatch.database.TransactionManager;
import com.dgut.skillmatch.exception.ValidationException;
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
import com.dgut.skillmatch.util.ValidationUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P8-B 加固验收(P1-5 外键前置校验 / P1-6 年级与简介长度,GAP-15 / GAP-12 对照行):
 * - P1-5:savePreference 的岗位类别、createJob 的技能,服务层先查存在性,
 *   不存在 → 明确 VAL 文案(不再落 FK 兜底 DataAccessException「系统繁忙」);
 *   存在 → 正路径正常落库(正/负两侧对照);类别 null 仍为合法可选项;
 * - P1-6:年级 ≤20、个人简介 ≤1000,恰好上界放行、上界 +1 拒绝,
 *   覆盖注册 / 本人改档 / 管理员代维护三条路径,拒绝不改库不落库。
 *
 * <p>夹具用户 tp8b 前缀(用户名正则不允许连字符,不在 wipeTestRows 的 t-% 通配内),
 * @BeforeAll/@AfterAll 自清 tp8b 行(含岗位行)再走 DbFixture.wipeTestRows()。
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class P8bFkAndLengthValidationTest {

    private static final String USERNAME = "tp8bstu";
    private static final String PASSWORD = "Demo@Pass123";
    private static final String STUDENT_NO = "20248201";
    private static long studentUser;
    private static long studentId;
    private static long adminUser;
    private static long categoryId;
    private static long javaSkill;
    private static long majorId;

    @BeforeAll
    static void seedFixture() {
        DbFixture.wipeTestRows();
        wipeTp8bRows();
        studentUser = DbFixture.insertTestUser(USERNAME, Role.STUDENT, "P8B学生");
        studentId = DbFixture.insertTestStudent(studentUser, STUDENT_NO, "P8B学生", true);
        adminUser = DbFixture.insertTestUser("tp8badm", Role.ADMIN, "P8B管理员");
        categoryId = DbFixture.queryLong(
                "SELECT id FROM job_categories WHERE name = '后端开发'");
        javaSkill = DbFixture.queryLong("SELECT id FROM skills WHERE name = 'Java'");
        majorId = DbFixture.queryLong("SELECT id FROM majors WHERE name = '软件工程'");
        assertTrue(categoryId > 0 && javaSkill > 0 && majorId > 0,
                "种子应含 后端开发类别 / Java 技能 / 软件工程专业(前置)");
    }

    @AfterAll
    static void cleanUp() {
        wipeTp8bRows();
        DbFixture.wipeTestRows();
    }

    // ------------------------------------------------------------ P1-5 savePreference 前置校验

    @Test
    @Order(1)
    @DisplayName("P1-5:savePreference 岗位类别:存在正常落库,不存在 VAL 不改库,null 合法")
    void savePreferenceValidatesCategoryBeforeUpsert() {
        StudentService svc = studentService();
        Session stu = studentSession();

        // 正路径:存在的类别 → 正常 upsert 落库。
        assertDoesNotThrow(() -> svc.savePreference(stu, studentId, categoryId, "广州",
                3_000, 5_000, null, null, null));
        assertEquals(categoryId, DbFixture.queryLong(
                        "SELECT preferred_category_id FROM career_preferences"
                                + " WHERE student_id = " + studentId),
                "存在类别正常落库(preferred_category_id)");

        // 负路径:不存在的类别 → 明确 VAL 文案(不是「系统繁忙」),既有行不被覆盖。
        ValidationException missing = assertThrows(ValidationException.class,
                () -> svc.savePreference(stu, studentId, 999_999L, "深圳",
                        4_000, 6_000, null, null, null),
                "不存在的岗位类别应被拒绝");
        assertTrue(missing.getMessage().contains("岗位类别不存在"),
                "VAL 文案: " + missing.getMessage());
        assertEquals(categoryId, DbFixture.queryLong(
                        "SELECT preferred_category_id FROM career_preferences"
                                + " WHERE student_id = " + studentId),
                "拒绝不改写既有偏好行");

        // null 类别仍为合法可选项:不触发存在性校验,正常清空类别。
        assertDoesNotThrow(() -> svc.savePreference(stu, studentId, null, "东莞",
                3_000, 5_000, null, null, null));
        assertEquals("NULL_CATEGORY", DbFixture.queryString(
                        "SELECT CASE WHEN preferred_category_id IS NULL THEN 'NULL_CATEGORY'"
                                + " ELSE 'SET' END FROM career_preferences"
                                + " WHERE student_id = " + studentId),
                "null 类别为合法可选项(不报 FK)");
    }

    // ------------------------------------------------------------ P1-5 createJob 前置校验

    @Test
    @Order(2)
    @DisplayName("P1-5:createJob 技能:存在正常建 DRAFT,不存在 VAL 不落库")
    void createJobValidatesSkillBeforeInsert() {
        JobService jobSvc = jobService();
        long jobsBefore = DbFixture.count("jobs", "WHERE title LIKE 'tp8b%'");

        // 正路径:存在的技能 → 正常建 DRAFT 岗位,技能行落库。
        long jobId = jobSvc.createJob(adminSession(),
                new Job(0L, "tp8b 正路径岗位", categoryId, "P8B科技", "广州",
                        3_000, 5_000, EducationRequirement.BACHELOR, 2026, 2028,
                        "P8B 正路径岗位描述", "P8B 正路径职责描述",
                        EmploymentType.INTERNSHIP, WorkMode.ONSITE,
                        JobStatus.DRAFT, null, null),
                List.of(new JobSkill(0L, javaSkill, "Java",
                        RequirementType.REQUIRED, 3, new BigDecimal("1.5"))),
                List.of(new JobMajor(0L, majorId, "软件工程", "计算机类",
                        RequirementType.REQUIRED)));
        assertTrue(jobId > 0, "存在技能正常建岗位(返回正 id)");
        assertEquals("DRAFT", DbFixture.queryString(
                        "SELECT status FROM jobs WHERE id = " + jobId),
                "新建岗位保存为 DRAFT");
        assertEquals(javaSkill, DbFixture.queryLong(
                        "SELECT skill_id FROM job_skills WHERE job_id = " + jobId),
                "技能关联行按传入 skill_id 落库");

        // 负路径:不存在的技能 → 明确 VAL 文案(不是「系统繁忙」),岗位不落库。
        ValidationException missing = assertThrows(ValidationException.class,
                () -> jobSvc.createJob(adminSession(),
                        new Job(0L, "tp8b 幻影技能岗位", categoryId, "P8B科技", "广州",
                                3_000, 5_000, EducationRequirement.BACHELOR, 2026, 2028,
                                "P8B 负路径岗位描述", "P8B 负路径职责描述",
                                EmploymentType.INTERNSHIP, WorkMode.ONSITE,
                                JobStatus.DRAFT, null, null),
                        List.of(new JobSkill(0L, 999_999L, "幻影技能",
                                RequirementType.REQUIRED, 3, new BigDecimal("1.5"))),
                        List.of(new JobMajor(0L, majorId, "软件工程", "计算机类",
                                RequirementType.REQUIRED))),
                "不存在的技能应被拒绝");
        assertTrue(missing.getMessage().contains("技能不存在"),
                "VAL 文案: " + missing.getMessage());
        assertEquals(jobsBefore + 1, DbFixture.count("jobs", "WHERE title LIKE 'tp8b%'"),
                "负路径失败不落库:只有正路径一行岗位");
    }

    // ------------------------------------------------------------ P1-6 年级/简介三路径

    @Test
    @Order(3)
    @DisplayName("P1-6:年级 ≤20 / 简介 ≤1000:上界放行,上界+1 三路径全拒且不改库")
    void gradeAndBioMaxBoundariesAcrossPaths() {
        StudentService svc = studentService();
        Session stu = studentSession();
        Session adm = adminSession();
        int gradeMax = ValidationUtils.GRADE_MAX_LENGTH;
        int bioMax = ValidationUtils.BIO_MAX_LENGTH;

        // 上界恰好放行(本人改档):grade 20 字 / bio 1000 字。
        assertDoesNotThrow(() -> svc.updateOwnProfile(stu, "P8B学生", null,
                "级".repeat(gradeMax), EducationLevel.BACHELOR, 2028,
                "简".repeat(bioMax)));
        assertEquals("级".repeat(gradeMax), DbFixture.queryString(
                        "SELECT grade FROM students WHERE id = " + studentId),
                "上界年级(20 字)正常落库");
        assertEquals("简".repeat(bioMax), DbFixture.queryString(
                        "SELECT bio FROM students WHERE id = " + studentId),
                "上界简介(1000 字)正常落库");

        // 上界 +1:本人改档路径拒绝,库里保持上界值不变。
        ValidationException ownGrade = assertThrows(ValidationException.class,
                () -> svc.updateOwnProfile(stu, "P8B学生", null,
                        "级".repeat(gradeMax + 1), EducationLevel.BACHELOR, 2028, null),
                "21 字年级(本人改档)应被拒绝");
        assertTrue(ownGrade.getMessage().contains("年级"),
                "本人改档年级文案: " + ownGrade.getMessage());
        ValidationException ownBio = assertThrows(ValidationException.class,
                () -> svc.updateOwnProfile(stu, "P8B学生", null, null,
                        EducationLevel.BACHELOR, 2028, "简".repeat(bioMax + 1)),
                "1001 字简介(本人改档)应被拒绝");
        assertTrue(ownBio.getMessage().contains("个人简介"),
                "本人改档简介文案: " + ownBio.getMessage());
        assertEquals("级".repeat(gradeMax), DbFixture.queryString(
                        "SELECT grade FROM students WHERE id = " + studentId),
                "拒绝后年级保持原值(未半途改库)");

        // 上界 +1:管理员代维护路径同样拒绝。
        ValidationException admGrade = assertThrows(ValidationException.class,
                () -> svc.adminUpdateProfile(adm, studentId, "P8B学生", null,
                        "级".repeat(gradeMax + 1), EducationLevel.BACHELOR, 2028, null),
                "21 字年级(管理员代维护)应被拒绝");
        assertTrue(admGrade.getMessage().contains("年级"),
                "管理员路径年级文案: " + admGrade.getMessage());
        ValidationException admBio = assertThrows(ValidationException.class,
                () -> svc.adminUpdateProfile(adm, studentId, "P8B学生", null, null,
                        EducationLevel.BACHELOR, 2028, "简".repeat(bioMax + 1)),
                "1001 字简介(管理员代维护)应被拒绝");
        assertTrue(admBio.getMessage().contains("个人简介"),
                "管理员路径简介文案: " + admBio.getMessage());

        // 上界 +1:注册路径同样拒绝,且不落用户行。
        ValidationException regGrade = assertThrows(ValidationException.class,
                () -> authService().register("tp8bgrd", PASSWORD, "20248202", "年级超长",
                        null, "级".repeat(gradeMax + 1),
                        EducationLevel.BACHELOR, 2028, null),
                "21 字年级(注册)应被拒绝");
        assertTrue(regGrade.getMessage().contains("年级"),
                "注册路径年级文案: " + regGrade.getMessage());
        assertEquals(0, DbFixture.count("users", "WHERE username = 'tp8bgrd'"),
                "注册拒绝不落 users 行");
        ValidationException regBio = assertThrows(ValidationException.class,
                () -> authService().register("tp8bbio", PASSWORD, "20248203", "简介超长",
                        null, "2024级", EducationLevel.BACHELOR, 2028,
                        "简".repeat(bioMax + 1)),
                "1001 字简介(注册)应被拒绝");
        assertTrue(regBio.getMessage().contains("个人简介"),
                "注册路径简介文案: " + regBio.getMessage());
        assertEquals(0, DbFixture.count("users", "WHERE username = 'tp8bbio'"),
                "注册拒绝不落 users 行");
    }

    // ------------------------------------------------------------ 装配与清理

    /** 自清 tp8b 前缀行(用户名无连字符,不在 wipeTestRows 的 t-% 通配内;幂等)。
     * 岗位按 title 前缀清(job_skills/job_majors 随 job_id 级联),
     * 其余画像关联行按学生归属清,最后删学生/用户行。 */
    private static void wipeTp8bRows() {
        DbFixture.manager().withConn(conn -> {
            DbFixture.guard(conn);
            try (var st = conn.createStatement()) {
                st.execute("DELETE FROM jobs WHERE title LIKE 'tp8b%'");
                st.execute("DELETE FROM match_results WHERE student_id IN"
                        + " (SELECT s.id FROM students s JOIN users u ON s.user_id = u.id"
                        + "  WHERE u.username LIKE 'tp8b%')");
                st.execute("DELETE FROM recommendation_runs WHERE student_id IN"
                        + " (SELECT s.id FROM students s JOIN users u ON s.user_id = u.id"
                        + "  WHERE u.username LIKE 'tp8b%')");
                st.execute("DELETE FROM career_preferences WHERE student_id IN"
                        + " (SELECT s.id FROM students s JOIN users u ON s.user_id = u.id"
                        + "  WHERE u.username LIKE 'tp8b%')");
                st.execute("DELETE FROM student_certificates WHERE student_id IN"
                        + " (SELECT s.id FROM students s JOIN users u ON s.user_id = u.id"
                        + "  WHERE u.username LIKE 'tp8b%')");
                st.execute("DELETE FROM student_experiences WHERE student_id IN"
                        + " (SELECT s.id FROM students s JOIN users u ON s.user_id = u.id"
                        + "  WHERE u.username LIKE 'tp8b%')");
                st.execute("DELETE FROM student_projects WHERE student_id IN"
                        + " (SELECT s.id FROM students s JOIN users u ON s.user_id = u.id"
                        + "  WHERE u.username LIKE 'tp8b%')");
                st.execute("DELETE FROM student_skills WHERE student_id IN"
                        + " (SELECT s.id FROM students s JOIN users u ON s.user_id = u.id"
                        + "  WHERE u.username LIKE 'tp8b%')");
                st.execute("DELETE FROM students WHERE user_id IN"
                        + " (SELECT id FROM users WHERE username LIKE 'tp8b%')");
                st.execute("DELETE FROM users WHERE username LIKE 'tp8b%'");
            }
            return null;
        });
    }

    private static Session studentSession() {
        return new Session(studentUser, USERNAME, Role.STUDENT, "P8B学生");
    }

    private static Session adminSession() {
        return new Session(adminUser, "tp8badm", Role.ADMIN, "P8B管理员");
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

    private static AuthService authService() {
        ConnectionManager m = DbFixture.manager();
        return new AuthService(new UserDao(m), new StudentDao(m), new TransactionManager(m));
    }
}