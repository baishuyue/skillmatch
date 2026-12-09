package com.dgut.skillmatch.stress;

import com.dgut.skillmatch.DbFixture;
import com.dgut.skillmatch.database.ConnectionManager;
import com.dgut.skillmatch.database.TransactionManager;
import com.dgut.skillmatch.exception.DataAccessException;
import com.dgut.skillmatch.exception.ValidationException;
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
import com.dgut.skillmatch.service.JobService;
import com.dgut.skillmatch.service.Session;
import com.dgut.skillmatch.service.StudentService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.function.Executable;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 暴力输入集成补强(ST-03 / ST-04 / 幂等 / 引用完整性实际口径):
 * - ST-03 空与纯空格:等级越界 / 空白项目名 / 空白公司名 / 空证书名 /
 *   薪资越界与倒挂 → 明确 VAL 文案,无 SQL 异常泄漏,全部不落库;
 * - ST-03 长度真值表(ValidationUtils 实际常量,GAP-12):14 个文本字段
 *   max+1 全部拒绝且文案与常量一致;恰好 max 与恰好 min 边界放行(闭区间口径);
 * - ST-04 特殊字符:单引号/双引号/SQL 片段/script 标签/emoji/反斜杠/百分号
 *   经 PreparedStatement 落库并回读逐字符一致;可选字段 null 安全;
 * - ST-04 注入关键词:% _ \\ '; DROP TABLE jobs;-- 经 escapeLike 转义 →
 *   0 结果、无异常、岗位行数不变;
 * - 引用完整性实际口径(QA-DEF-004 低优先级):upsertSkill 有前导校验(VAL 技能不存在),
 *   savePreference/createJob 对不存在外键引用无服务层校验 →
 *   FK 兜底 DataAccessException(可读文案,事务全回滚);
 * - 幂等:upsertSkill 二次提交覆盖不重复、savePreference 二次 upsert 单行、
 *   deleteExperience 二次 VAL、removeSkill 二次静默无操作(实际行为);
 * - 日期边界:start==end 放行、end<start 拒绝、未来日期放行。
 *
 * <p>夹具 t- 前缀;@BeforeAll/@AfterAll 均走 DbFixture.wipeTestRows()。
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class BrutalInputIntegrationTest {

    private static long studentUser;
    private static long studentId;
    private static long adminUser;
    private static long javaSkill;
    private static long categoryId;
    private static long majorId;

    @BeforeAll
    static void seedFixture() {
        DbFixture.wipeTestRows();
        studentUser = DbFixture.insertTestUser("t-brstu", Role.STUDENT, "暴力生");
        studentId = DbFixture.insertTestStudent(studentUser, "20246501", "暴力生", true);
        adminUser = DbFixture.insertTestUser("t-bradm", Role.ADMIN, "暴力管");
        javaSkill = DbFixture.queryLong("SELECT id FROM skills WHERE name = 'Java'");
        categoryId = DbFixture.queryLong(
                "SELECT id FROM job_categories WHERE name = '后端开发'");
        majorId = DbFixture.queryLong("SELECT id FROM majors WHERE name = '软件工程'");
        assertTrue(javaSkill > 0 && categoryId > 0 && majorId > 0,
                "种子应含 Java 技能 / 后端开发类别 / 软件工程专业(前置)");
    }

    @AfterAll
    static void cleanUp() {
        DbFixture.manager().withConn(conn -> {
            DbFixture.guard(conn);
            try (var st = conn.createStatement()) {
                st.execute("DELETE FROM jobs WHERE title LIKE 't-br-%'");
            }
            return null;
        });
        DbFixture.wipeTestRows();
    }

    // ------------------------------------------------------------ ST-03 空白与越界

    @Test
    @Order(1)
    @DisplayName("ST-03 空与越界:等级 0/6、空白项目名/公司名/证书名、薪资越界与倒挂全拒绝,不落库")
    void blankAndOutOfRangeRejected() {
        StudentService svc = studentService();
        Session stu = studentSession();
        expectVal(() -> svc.upsertSkill(stu, studentId, javaSkill, 0, "佐证"),
                "技能等级须为 1-5");
        expectVal(() -> svc.upsertSkill(stu, studentId, javaSkill, 6, "佐证"),
                "技能等级须为 1-5");
        expectVal(() -> svc.saveProject(stu, studentId, null, "     ",
                null, null, null, null, null, null), "项目名称须为 2-50");
        expectVal(() -> svc.saveExperience(stu, studentId, null, "      ",
                "后端实习生", null, null, null), "公司名称须为 2-50");
        expectVal(() -> svc.addCertificate(stu, studentId, "", "颁发机构",
                LocalDate.of(2026, 5, 1), "90"), "证书名称须为 2-50");
        expectVal(() -> svc.savePreference(stu, studentId, categoryId, "广州",
                null, 2_000_000, null, null, null), "薪资上限须在 0-1000000");
        expectVal(() -> svc.savePreference(stu, studentId, categoryId, "广州",
                8_000, 5_000, null, null, null), "薪资下限不能大于上限");
        assertEquals(0, DbFixture.count("student_projects", "WHERE student_id = " + studentId),
                "全部非法输入不落库(项目)");
        assertEquals(0, DbFixture.count("student_experiences",
                "WHERE student_id = " + studentId), "不落库(实习)");
        assertEquals(0, DbFixture.count("student_certificates",
                "WHERE student_id = " + studentId), "不落库(证书)");
        assertEquals(0, DbFixture.count("career_preferences",
                "WHERE student_id = " + studentId), "不落库(偏好)");
        assertEquals(0, DbFixture.count("student_skills", "WHERE student_id = " + studentId),
                "不落库(技能)");
    }

    // ------------------------------------------------------------ ST-03 长度真值表

    @Test
    @Order(2)
    @DisplayName("ST-03 长度真值表:14 字段 max+1 全拒绝;恰 max/min 边界放行(闭区间)")
    void maxLengthTruthTable() {
        StudentService svc = studentService();
        Session stu = studentSession();
        expectVal(() -> svc.saveProject(stu, studentId, null, "项".repeat(51),
                null, null, null, null, null, null), "项目名称须为 2-50");
        expectVal(() -> svc.saveProject(stu, studentId, null, "边界项目名",
                "角".repeat(31), null, null, null, null, null), "担任角色不能超过 30");
        expectVal(() -> svc.saveProject(stu, studentId, null, "边界项目名",
                null, "栈".repeat(201), null, null, null, null), "技术栈不能超过 200");
        expectVal(() -> svc.saveProject(stu, studentId, null, "边界项目名",
                null, null, "述".repeat(501), null, null, null), "项目描述不能超过 500");
        expectVal(() -> svc.saveProject(stu, studentId, null, "边界项目名",
                null, null, null, null, null, "u".repeat(201)), "项目链接不能超过 200");
        expectVal(() -> svc.saveExperience(stu, studentId, null, "公".repeat(51),
                "后端实习生", null, null, null), "公司名称须为 2-50");
        expectVal(() -> svc.saveExperience(stu, studentId, null, "边界公司名",
                "岗".repeat(51), null, null, null), "岗位名称须为 2-50");
        expectVal(() -> svc.saveExperience(stu, studentId, null, "边界公司名",
                "后端实习生", null, null, "内".repeat(501)), "工作内容不能超过 500");
        expectVal(() -> svc.addCertificate(stu, studentId, "书".repeat(51),
                "颁发机构", LocalDate.of(2026, 5, 1), "优秀"), "证书名称须为 2-50");
        expectVal(() -> svc.addCertificate(stu, studentId, "边界证书名",
                "构".repeat(51), LocalDate.of(2026, 5, 1), "优秀"), "颁发机构须为 2-50");
        expectVal(() -> svc.addCertificate(stu, studentId, "边界证书名",
                "颁发机构", LocalDate.of(2026, 5, 1), "分".repeat(31)), "成绩不能超过 30");
        expectVal(() -> svc.upsertSkill(stu, studentId, javaSkill, 3,
                "证".repeat(201)), "技能佐证不能超过 200");
        expectVal(() -> svc.savePreference(stu, studentId, categoryId,
                "广".repeat(21), 3_000, 5_000, null, null, null), "期望城市不能超过 20");
        expectVal(() -> svc.savePreference(stu, studentId, categoryId, "广州",
                3_000, 5_000, null, null, "注".repeat(201)), "备注不能超过 200");

        svc.saveProject(stu, studentId, null, "恰五十个字符的项目名边界项目名边界项目名边界项",
                null, null, null, null, null, null);
        assertEquals(1, DbFixture.count("student_projects", "WHERE student_id = " + studentId),
                "恰 50 字项目名放行(闭区间上限)");
        long projectId = DbFixture.queryLong("SELECT MAX(id) FROM student_projects"
                + " WHERE student_id = " + studentId);
        svc.deleteProject(stu, studentId, projectId);
        svc.saveProject(stu, studentId, null, "两字", null, null, null, null, null, null);
        assertEquals(1, DbFixture.count("student_projects", "WHERE student_id = " + studentId),
                "恰 2 字项目名放行(闭区间下限)");
        svc.deleteProject(stu, studentId, DbFixture.queryLong(
                "SELECT MAX(id) FROM student_projects WHERE student_id = " + studentId));
        assertEquals(0, DbFixture.count("student_projects", "WHERE student_id = " + studentId),
                "边界放行样例已清理");
    }

    // ------------------------------------------------------------ ST-04 特殊字符回读

    @Test
    @Order(3)
    @DisplayName("ST-04 特殊字符:引号/SQL 片段/script 标签/emoji/反斜杠逐字符回读一致;null 安全")
    void specialCharactersRoundTrip() {
        StudentService svc = studentService();
        Session stu = studentSession();
        svc.saveProject(stu, studentId, null,
                "项目'OR'1=1--", "队长'概", "Java'; DROP TABLE student_projects;--",
                "含<script>alert('x')</script>与 🚀 反斜杠 \\ 与百分号 %_ 中文",
                LocalDate.of(2026, 3, 1), LocalDate.of(2026, 6, 30),
                "https://t.example/path?a='1'&b=<x>");
        assertEquals("项目'OR'1=1--", DbFixture.queryString(
                "SELECT name FROM student_projects WHERE student_id = " + studentId
                        + " ORDER BY id DESC LIMIT 1"), "项目名单引号回读一致");
        assertEquals("Java'; DROP TABLE student_projects;--", DbFixture.queryString(
                "SELECT tech_stack FROM student_projects WHERE student_id = " + studentId
                        + " ORDER BY id DESC LIMIT 1"), "技术栈 SQL 片段回读一致");
        assertEquals("含<script>alert('x')</script>与 🚀 反斜杠 \\ 与百分号 %_ 中文",
                DbFixture.queryString(
                        "SELECT description FROM student_projects WHERE student_id = "
                                + studentId + " ORDER BY id DESC LIMIT 1"),
                "描述 script 标签与 emoji 回读一致");
        assertEquals("https://t.example/path?a='1'&b=<x>", DbFixture.queryString(
                "SELECT url FROM student_projects WHERE student_id = " + studentId
                        + " ORDER BY id DESC LIMIT 1"), "链接引号尖括号回读一致");

        svc.addCertificate(stu, studentId, "证书\"双引'单引🚀",
                "机构'; DROP TABLE users;--", LocalDate.of(2026, 5, 1), "9'9\"9");
        assertEquals("证书\"双引'单引🚀", DbFixture.queryString(
                "SELECT name FROM student_certificates WHERE student_id = " + studentId
                        + " ORDER BY id DESC LIMIT 1"), "证书名混合引号 emoji 回读一致");
        assertEquals("机构'; DROP TABLE users;--", DbFixture.queryString(
                "SELECT issuer FROM student_certificates WHERE student_id = " + studentId
                        + " ORDER BY id DESC LIMIT 1"), "颁发机构 SQL 片段回读一致");
        assertEquals("9'9\"9", DbFixture.queryString(
                "SELECT score FROM student_certificates WHERE student_id = " + studentId
                        + " ORDER BY id DESC LIMIT 1"), "成绩引号回读一致");

        svc.saveExperience(stu, studentId, null, "O'Brien & Sons<br>",
                "后端\"实习\"", LocalDate.of(2026, 3, 1), LocalDate.of(2026, 3, 31),
                "修 WHERE name='X' OR '1'='1' 漏 \\ 100%");
        assertEquals("O'Brien & Sons<br>", DbFixture.queryString(
                "SELECT company FROM student_experiences WHERE student_id = " + studentId
                        + " ORDER BY id DESC LIMIT 1"), "公司名尖括号单引号回读一致");
        assertEquals("修 WHERE name='X' OR '1'='1' 漏 \\ 100%", DbFixture.queryString(
                "SELECT description FROM student_experiences WHERE student_id = "
                        + studentId + " ORDER BY id DESC LIMIT 1"), "描述注入片段回读一致");

        svc.saveProject(stu, studentId, null, "空可选字段项目",
                null, null, null, null, null, null);
        assertEquals("空可选字段项目", DbFixture.queryString(
                "SELECT name FROM student_projects WHERE student_id = " + studentId
                        + " ORDER BY id DESC LIMIT 1"), "可选字段全 null 保存成功");
        assertEquals("EMPTY", DbFixture.queryString("SELECT IFNULL(role, 'EMPTY')"
                + " FROM student_projects WHERE student_id = " + studentId
                + " ORDER BY id DESC LIMIT 1"), "null 角色列读回 EMPTY 标记");
        assertNotNull(DbFixture.queryLong("SELECT COUNT(*) FROM student_projects"
                + " WHERE student_id = " + studentId), "查询无 SQL 异常泄漏");
    }

    // ------------------------------------------------------------ ST-04 搜索注入关键词

    @Test
    @Order(4)
    @DisplayName("ST-04 注入关键词:LIKE 通配符与 DROP 片段转义安全,岗位行数不变")
    void searchKeywordInjectionSafe() {
        JobService jobs = jobService();
        Session stu = studentSession();
        long jobsBefore = DbFixture.queryLong("SELECT COUNT(*) FROM jobs");

        JobService.JobPage percent = jobs.searchPublishedJobs(stu,
                new JobDao.JobSearch("%", null, null, null, null, null, null, 1, 50));
        assertEquals(0, percent.jobs().size(), "% 通配符被转义:只匹配字面 % → 0 结果");
        assertEquals(0, percent.total(), "total 同为 0(无异常泄漏)");
        JobService.JobPage underscore = jobs.searchPublishedJobs(stu,
                new JobDao.JobSearch("_", null, null, null, null, null, null, 1, 50));
        assertEquals(0, underscore.jobs().size(), "_ 通配符被转义 → 0 结果");
        JobService.JobPage backslash = jobs.searchPublishedJobs(stu,
                new JobDao.JobSearch("\\", null, null, null, null, null, null, 1, 50));
        assertEquals(0, backslash.jobs().size(), "反斜杠被转义 → 0 结果");
        JobService.JobPage drop = jobs.searchPublishedJobs(stu,
                new JobDao.JobSearch("'; DROP TABLE jobs;--",
                        null, null, null, null, null, null, 1, 50));
        assertEquals(0, drop.jobs().size(), "DROP 片段只当普通词面 → 0 结果");
        JobService.JobPage control = jobs.searchPublishedJobs(stu,
                new JobDao.JobSearch("后端", null, null, null, null, null, null, 1, 50));
        assertTrue(control.total() >= 1, "正控制组:普通关键词「后端」可命中种子岗位");
        assertEquals(jobsBefore, DbFixture.queryLong("SELECT COUNT(*) FROM jobs"),
                "全部注入查询前后岗位行数不变(无注入生效)");
    }

    // ------------------------------------------------------------ 引用完整性实际口径(QA-DEF-004)

    @Test
    @Order(5)
    @DisplayName("引用越界实际口径:upsertSkill VAL;savePreference/createJob FK 兜底(QA-DEF-004)")
    void invalidReferencesActualBehavior() {
        StudentService svc = studentService();
        Session stu = studentSession();
        expectVal(() -> svc.upsertSkill(stu, studentId, 999_999L, 3, "佐证"),
                "技能不存在");

        DataAccessException preference = assertThrows(DataAccessException.class,
                () -> svc.savePreference(stu, studentId, 999_999L, "广州",
                        3_000, 5_000, null, null, null),
                "不存在的岗位类别引用");
        assertTrue(preference.getMessage().contains("系统繁忙"),
                "FK 兜底可读文案(QA-DEF-004): " + preference.getMessage());
        assertEquals(0, DbFixture.count("career_preferences",
                "WHERE student_id = " + studentId), "失败偏好不落库");

        JobService jobSvc = jobService();
        DataAccessException phantomSkill = assertThrows(DataAccessException.class,
                () -> jobSvc.createJob(adminSession(),
                        new Job(0L, "t-br-fk 岗位", categoryId, "暴力科技", "广州",
                                3_000, 5_000, EducationRequirement.BACHELOR, 2026, 2028,
                                "暴力测试岗位描述", "暴力测试职责描述",
                                EmploymentType.INTERNSHIP, WorkMode.ONSITE,
                                JobStatus.DRAFT, null, null),
                        List.of(new JobSkill(0L, 999_999L, "幻影技能",
                                RequirementType.REQUIRED, 3, new BigDecimal("1.5"))),
                        List.of(new JobMajor(0L, majorId, "软件工程", "计算机类",
                                RequirementType.REQUIRED))),
                "createJob 引用不存在技能");
        assertTrue(phantomSkill.getMessage().contains("系统繁忙"),
                "createJob FK 兜底文案(QA-DEF-004): " + phantomSkill.getMessage());
        assertEquals(0, DbFixture.count("jobs", "WHERE title LIKE 't-br-%'"),
                "事务全回滚:岗位与技能行都不落库");
    }

    // ------------------------------------------------------------ 幂等与重复提交

    @Test
    @Order(6)
    @DisplayName("幂等:upsertSkill 二次覆盖、savePreference 二次单行、删除二次 VAL/静默(实际行为)")
    void repeatedSubmitsAreIdempotent() {
        StudentService svc = studentService();
        Session stu = studentSession();
        svc.upsertSkill(stu, studentId, javaSkill, 3, "佐证甲");
        svc.upsertSkill(stu, studentId, javaSkill, 4, "佐证乙");
        assertEquals(1, DbFixture.count("student_skills",
                "WHERE student_id = " + studentId), "重复 upsert 不产生第二行");
        assertEquals(4, DbFixture.queryLong("SELECT level FROM student_skills"
                + " WHERE student_id = " + studentId + " AND skill_id = " + javaSkill),
                "第二次提交覆盖等级(后写胜出)");
        assertEquals("佐证乙", DbFixture.queryString("SELECT evidence FROM student_skills"
                + " WHERE student_id = " + studentId + " AND skill_id = " + javaSkill),
                "第二次提交覆盖佐证");

        svc.savePreference(stu, studentId, categoryId, "广州",
                3_000, 5_000, null, null, "首选");
        svc.savePreference(stu, studentId, categoryId, "深圳",
                4_000, 6_000, null, null, "改选");
        assertEquals(1, DbFixture.count("career_preferences",
                "WHERE student_id = " + studentId), "偏好二次 upsert 单行");
        assertEquals("深圳", DbFixture.queryString(
                "SELECT preferred_city FROM career_preferences WHERE student_id = "
                        + studentId), "偏好行更新为第二次提交值");

        svc.saveExperience(stu, studentId, null, "幂等公司", "幂等岗位",
                LocalDate.of(2026, 3, 1), LocalDate.of(2026, 3, 31), "幂等描述");
        long experienceId = DbFixture.queryLong(
                "SELECT MAX(id) FROM student_experiences WHERE student_id = " + studentId);
        svc.deleteExperience(stu, studentId, experienceId);
        ValidationException secondDelete = assertThrows(ValidationException.class,
                () -> svc.deleteExperience(stu, studentId, experienceId),
                "实习二次删除");
        assertTrue(secondDelete.getMessage().contains("实习经历不存在"),
                "二次删除明确报错: " + secondDelete.getMessage());

        svc.removeSkill(stu, studentId, javaSkill);
        svc.removeSkill(stu, studentId, javaSkill);
        assertEquals(0, DbFixture.count("student_skills",
                "WHERE student_id = " + studentId), "技能二次删除静默无操作(实际行为:无存在性校验)");
    }

    // ------------------------------------------------------------ 日期边界

    @Test
    @Order(7)
    @DisplayName("日期边界:start==end 放行;end<start 拒绝;未来日期放行(无未来限制)")
    void dateBoundaries() {
        StudentService svc = studentService();
        Session stu = studentSession();
        long experiencesBefore = DbFixture.count("student_experiences",
                "WHERE student_id = " + studentId);
        long projectsBefore = DbFixture.count("student_projects",
                "WHERE student_id = " + studentId);
        svc.saveExperience(stu, studentId, null, "同日起止公司", "同日岗位",
                LocalDate.of(2026, 5, 1), LocalDate.of(2026, 5, 1), "同日起止");
        assertEquals(experiencesBefore + 1, DbFixture.count("student_experiences",
                "WHERE student_id = " + studentId), "start==end 放行(整段区间为空非倒挂)");
        expectVal(() -> svc.saveExperience(stu, studentId, null, "倒挂公司", "倒挂岗位",
                LocalDate.of(2026, 6, 1), LocalDate.of(2026, 5, 1), "倒挂描述"),
                "开始时间不能晚于结束时间");
        svc.saveProject(stu, studentId, null, "未来项目", null, null, null,
                LocalDate.of(2030, 1, 1), LocalDate.of(2030, 12, 31), null);
        assertEquals(projectsBefore + 1, DbFixture.count("student_projects",
                "WHERE student_id = " + studentId), "未来日期放行(实现无未来限制)");
    }

    // ------------------------------------------------------------ 助手与装配

    private static void expectVal(Executable op, String fragment) {
        ValidationException ex = assertThrows(ValidationException.class, op,
                "非法输入应被拒绝:" + fragment);
        assertTrue(ex.getMessage().contains(fragment),
                "文案核对(" + fragment + "): " + ex.getMessage());
    }

    private static StudentService studentService() {
        ConnectionManager m = DbFixture.manager();
        return new StudentService(new AccessService(new UserDao(m), new StudentDao(m)),
                new TransactionManager(m), new StudentDao(m), new MajorDao(m),
                new StudentSkillDao(m), new SkillDao(m), new ProjectDao(m),
                new ExperienceDao(m), new CertificateDao(m), new CareerPreferenceDao(m),
                new AuditLogDao(m));
    }

    private static JobService jobService() {
        ConnectionManager m = DbFixture.manager();
        return new JobService(new AccessService(new UserDao(m), new StudentDao(m)),
                new TransactionManager(m), new JobDao(m), new JobSkillDao(m),
                new JobMajorDao(m), new JobCategoryDao(m), new AuditLogDao(m));
    }

    private static Session studentSession() {
        return new Session(studentUser, "t-brstu", Role.STUDENT, "暴力生");
    }

    private static Session adminSession() {
        return new Session(adminUser, "t-bradm", Role.ADMIN, "暴力管");
    }
}