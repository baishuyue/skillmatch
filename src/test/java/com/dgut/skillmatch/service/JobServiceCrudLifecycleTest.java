package com.dgut.skillmatch.service;

import com.dgut.skillmatch.DbFixture;
import com.dgut.skillmatch.database.ConnectionManager;
import com.dgut.skillmatch.database.TransactionManager;
import com.dgut.skillmatch.exception.AuthenticationException;
import com.dgut.skillmatch.exception.AuthorizationException;
import com.dgut.skillmatch.exception.BusinessException;
import com.dgut.skillmatch.exception.SkillMatchException;
import com.dgut.skillmatch.exception.ValidationException;
import com.dgut.skillmatch.model.EducationRequirement;
import com.dgut.skillmatch.model.EmploymentType;
import com.dgut.skillmatch.model.Job;
import com.dgut.skillmatch.model.JobMajor;
import com.dgut.skillmatch.model.JobSkill;
import com.dgut.skillmatch.model.JobStatus;
import com.dgut.skillmatch.model.JobSummary;
import com.dgut.skillmatch.model.RequirementType;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.model.WorkMode;
import com.dgut.skillmatch.repository.AuditLogDao;
import com.dgut.skillmatch.repository.JobCategoryDao;
import com.dgut.skillmatch.repository.JobDao;
import com.dgut.skillmatch.repository.JobMajorDao;
import com.dgut.skillmatch.repository.JobSkillDao;
import com.dgut.skillmatch.repository.SkillDao;
import com.dgut.skillmatch.repository.StudentDao;
import com.dgut.skillmatch.repository.UserDao;
import com.dgut.skillmatch.util.JsonUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

import java.math.BigDecimal;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * JobService 集成用例(GAP-14 补测,11.2 / AC-11 / AC-12 / AC-20):
 * - 列表与搜索:searchPublishedJobs 关键词 / 类别 / 城市 / 用工 / 办公过滤 +
 *   排序白名单 + 分页(越尾页),DRAFT/ARCHIVED 对非管理员不可见;
 * - 详情:getJobDetail 三角色可见性(已发布全员 / 草稿已归档仅管理员)+ 字段完整;
 * - 管理维护:publishJob(BIZ-002 无必需技能 / 审计 JOB_PUBLISH / 状态机 BIZ-003)、
 *   createJob 校验分支(VAL/BIZ-002)、listAllForAdmin(含 DRAFT/ARCHIVED);
 * - updateJob / archiveJob / deleteJob:按 8.2 状态机断言——仅 DRAFT 可编辑可删除、
 *   PUBLISHED → ARCHIVED 单向、非 DRAFT 删除被 BIZ-003 拒;
 *   字节码核验(javap 反编译三处状态闸门)证实主码条件正确,
 *   前版 QA-DEF-001..003 属误报已撤回(证据与结论见 docs/pipeline/qa-report.md)。
 *
 * <p>夹具岗位标题 t-js- 前缀,@AfterAll 直删(jobs 下游 job_skills/job_majors 级联),
 * 不触碰种子岗位;不产生推荐 / 路径 / 意向数据,无外键残留。
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class JobServiceCrudLifecycleTest {

    private static long studentUser;
    private static long teacherUser;
    private static long adminUser;
    private static long categoryId;
    private static String categoryName;
    private static long majorId;
    private static long javaSkill;
    private static long sqlSkill;
    /** 夹具草稿:t-js-full 经服务创建(含必需技能)/ t-js-pref 直插(仅优先技能)。 */
    private static long draftFullId;
    private static long draftPrefOnlyId;

    @BeforeAll
    static void seedFixture() {
        DbFixture.wipeTestRows();
        cleanLeftoverTestJobs();
        studentUser = DbFixture.insertTestUser("t-jsstu", Role.STUDENT, "岗位学生");
        DbFixture.insertTestStudent(studentUser, "20249101", "岗位学生", true);
        teacherUser = DbFixture.insertTestUser("t-jstea", Role.ADVISOR, "岗位老师");
        adminUser = DbFixture.insertTestUser("t-jsadm", Role.ADMIN, "岗位管理员");
        categoryId = DbFixture.queryLong(
                "SELECT id FROM job_categories WHERE name = '后端开发'");
        categoryName = DbFixture.queryString(
                "SELECT name FROM job_categories WHERE id = " + categoryId);
        majorId = DbFixture.queryLong("SELECT id FROM majors WHERE name = '软件工程'");
        javaSkill = DbFixture.queryLong("SELECT id FROM skills WHERE name = 'Java'");
        sqlSkill = DbFixture.queryLong("SELECT id FROM skills WHERE name = 'SQL'");
        assertTrue(categoryId > 0 && majorId > 0, "种子应含后端开发类别与软件工程专业");
        assertTrue(javaSkill > 0 && sqlSkill > 0, "种子应含 Java 与 SQL 技能");
        draftFullId = jobService().createJob(adminSession(),
                baseJob("t-js-full"), requiredJavaSkill(), softwareMajor());
        draftPrefOnlyId = insertPrefOnlyDraft();
        assertTrue(draftFullId > 0 && draftPrefOnlyId > 0, "夹具草稿应创建成功");
    }

    @AfterAll
    static void cleanUp() {
        cleanLeftoverTestJobs();
        DbFixture.wipeTestRows();
    }

    /** 只删 t-js- 前缀夹具岗位(下游 job_skills/job_majors ON DELETE CASCADE)。 */
    private static void cleanLeftoverTestJobs() {
        DbFixture.manager().withConn(conn -> {
            DbFixture.guard(conn);
            try (var ps = conn.prepareStatement(
                    "DELETE FROM jobs WHERE title LIKE 't-js-%'")) {
                ps.executeUpdate();
            }
            return null;
        });
    }

    /**
     * 直插一条仅 PREFERRED 技能的 DRAFT 草稿(t-js-pref)。
     * createJob 服务层强制 ≥1 REQUIRED(测试 3 的 BIZ-002 口径),该夹具绕开服务层直插,
     * 用于测试 4 publishJob 的 BIZ-002 分支(发布时按库内技能行复检)与草稿可见性用例。
     */
    private static long insertPrefOnlyDraft() {
        return DbFixture.manager().withConn(conn -> {
            DbFixture.guard(conn);
            long jobId;
            try (var ps = conn.prepareStatement(
                    "INSERT INTO jobs (title, category_id, company_name, city, salary_min,"
                            + " salary_max, education_requirement, graduation_year_min,"
                            + " graduation_year_max, description, responsibilities,"
                            + " employment_type, work_mode, status, source)"
                            + " VALUES ('t-js-pref', ?, '量桥科技', '东莞', 4000, 6000,"
                            + " 'BACHELOR', 2026, 2028, 't-js 岗位描述(测试自建)',"
                            + " 't-js 职责描述(测试自建)', 'INTERNSHIP', 'ONSITE',"
                            + " 'DRAFT', 't-js')",
                    Statement.RETURN_GENERATED_KEYS)) {
                ps.setLong(1, categoryId);
                ps.executeUpdate();
                try (var keys = ps.getGeneratedKeys()) {
                    keys.next();
                    jobId = keys.getLong(1);
                }
            }
            try (var skill = conn.prepareStatement(
                    "INSERT INTO job_skills (job_id, skill_id, importance, min_level, weight)"
                            + " VALUES (?, ?, 'PREFERRED', 2, 1.0)")) {
                skill.setLong(1, jobId);
                skill.setLong(2, sqlSkill);
                skill.executeUpdate();
            }
            try (var major = conn.prepareStatement(
                    "INSERT INTO job_majors (job_id, major_id, requirement_type)"
                            + " VALUES (?, ?, 'PREFERRED')")) {
                major.setLong(1, jobId);
                major.setLong(2, majorId);
                major.executeUpdate();
            }
            return jobId;
        });
    }

    // ------------------------------------------------------------ 创建

    @Test
    @Order(1)
    @DisplayName("createJob:管理员新建存 DRAFT,技能 REQUIRED 3 级 2.0 权重 + 专业要求落库")
    void createJobPersistsDraftWithSkillsAndMajors() {
        long jobId = jobService().createJob(adminSession(),
                baseJob("t-js-create"), requiredJavaSkill(), softwareMajor());
        assertTrue(jobId > 0, "新建应返回岗位 id");
        assertEquals("DRAFT", DbFixture.queryString(
                "SELECT status FROM jobs WHERE id = " + jobId), "新建岗位存为 DRAFT");
        JobService.JobDetail detail = jobService().getJobDetail(adminSession(), jobId);
        assertEquals("t-js-create", detail.job().title(), "标题回读一致");
        assertEquals(categoryName, detail.categoryName(), "类别名联查一致");
        assertEquals(1, detail.skills().size(), "夹具技能应落一行");
        assertEquals("Java", detail.skills().get(0).skillName(), "技能名联查一致");
        assertEquals(RequirementType.REQUIRED, detail.skills().get(0).importance());
        assertEquals(0, detail.skills().get(0).weight().compareTo(new BigDecimal("2.0")),
                "权重回读一致");
        assertEquals(3, detail.skills().get(0).minLevel(), "最低等级回读一致");
        assertEquals(1, detail.majors().size(), "专业要求应落一行");
        assertEquals("软件工程", detail.majors().get(0).majorName(), "专业名联查一致");
    }

    @Test
    @Order(2)
    @DisplayName("createJob 角色门槛:学生/老师 AUTH-004,未登录 AUTH-003")
    void createJobRoleGate() {
        assertAuth004(() -> jobService().createJob(studentSession(), baseJob("t-js-no1"),
                requiredJavaSkill(), softwareMajor()), "学生新建岗位");
        assertAuth004(() -> jobService().createJob(teacherSession(), baseJob("t-js-no2"),
                requiredJavaSkill(), softwareMajor()), "老师新建岗位");
        assertAuth003(() -> jobService().createJob(null, baseJob("t-js-no3"),
                requiredJavaSkill(), softwareMajor()), "未登录新建岗位");
    }

    @Test
    @Order(3)
    @DisplayName("createJob 校验分支:空技能 BIZ-002、无必需技能 BIZ-002、权重/等级/区间/类别/年份 VAL")
    void createJobValidationBranches() {
        JobService svc = jobService();
        Session admin = adminSession();
        ValidationException title = assertThrows(ValidationException.class,
                () -> svc.createJob(admin, jobOf("t", "东莞", 4000, 6000,
                        EducationRequirement.BACHELOR, 2026, 2028,
                        EmploymentType.INTERNSHIP, WorkMode.ONSITE),
                        requiredJavaSkill(), softwareMajor()),
                "1 字标题应拒绝");
        assertTrue(title.getMessage().contains("岗位名称须为 2-50"),
                "标题文案: " + title.getMessage());
        ValidationException company = assertThrows(ValidationException.class,
                () -> svc.createJob(admin,
                        new Job(0L, "t-js-okc", categoryId, "量", "东莞", 4000, 6000,
                                EducationRequirement.BACHELOR, 2026, 2028,
                                "描述(测试)", "职责(测试)", EmploymentType.INTERNSHIP,
                                WorkMode.ONSITE, JobStatus.DRAFT, null, null),
                        requiredJavaSkill(), softwareMajor()),
                "1 字公司名应拒绝");
        assertTrue(company.getMessage().contains("用人单位名称须为 2-50"),
                "单位文案: " + company.getMessage());
        ValidationException city = assertThrows(ValidationException.class,
                () -> svc.createJob(admin, jobOf("t-js-ok", "东", 4000, 6000,
                        EducationRequirement.BACHELOR, 2026, 2028,
                        EmploymentType.INTERNSHIP, WorkMode.ONSITE),
                        requiredJavaSkill(), softwareMajor()),
                "1 字城市应拒绝");
        assertTrue(city.getMessage().contains("工作城市须为 2-20"),
                "城市文案: " + city.getMessage());
        ValidationException salary = assertThrows(ValidationException.class,
                () -> svc.createJob(admin, jobOf("t-js-ok2", "东莞", 6000, 4000,
                        EducationRequirement.BACHELOR, 2026, 2028,
                        EmploymentType.INTERNSHIP, WorkMode.ONSITE),
                        requiredJavaSkill(), softwareMajor()),
                "薪资下限大于上限应拒绝");
        assertTrue(salary.getMessage().contains("薪资下限不能大于上限"),
                "薪资文案: " + salary.getMessage());
        ValidationException category = assertThrows(ValidationException.class,
                () -> svc.createJob(admin,
                        new Job(0L, "t-js-ok", 999_999L, "量桥科技", "东莞", 4000, 6000,
                                EducationRequirement.BACHELOR, 2026, 2028,
                                "描述(测试)", "职责(测试)", EmploymentType.INTERNSHIP,
                                WorkMode.ONSITE, JobStatus.DRAFT, null, null),
                        requiredJavaSkill(), softwareMajor()),
                        "类别不存在应拒绝");
        assertTrue(category.getMessage().contains("岗位类别不存在"),
                "类别文案: " + category.getMessage());
        ValidationException enums = assertThrows(ValidationException.class,
                () -> svc.createJob(admin, jobOf("t-js-ok", "东莞", 4000, 6000,
                        EducationRequirement.BACHELOR, 2026, 2028, null, WorkMode.ONSITE),
                        requiredJavaSkill(), softwareMajor()),
                        "用工类型缺省应拒绝");
        assertTrue(enums.getMessage().contains("请完整选择用工类型、办公方式与学历要求"),
                "枚举缺省文案: " + enums.getMessage());
        ValidationException years = assertThrows(ValidationException.class,
                () -> svc.createJob(admin, jobOf("t-js-ok", "东莞", 4000, 6000,
                        EducationRequirement.BACHELOR, 2030, 2026,
                        EmploymentType.INTERNSHIP, WorkMode.ONSITE),
                        requiredJavaSkill(), softwareMajor()),
                        "毕业年份下限大于上限应拒绝");
        assertTrue(years.getMessage().contains("毕业年份下限不能大于上限"),
                "年份文案: " + years.getMessage());
        ValidationException description = assertThrows(ValidationException.class,
                () -> svc.createJob(admin,
                        new Job(0L, "t-js-ok", categoryId, "量桥科技", "东莞", 4000, 6000,
                                EducationRequirement.BACHELOR, 2026, 2028,
                                "描".repeat(2001), "职责(测试)", EmploymentType.INTERNSHIP,
                                WorkMode.ONSITE, JobStatus.DRAFT, null, null),
                        requiredJavaSkill(), softwareMajor()),
                        "超长描述应拒绝");
        assertTrue(description.getMessage().contains("岗位描述不能超过 2000"),
                "描述文案: " + description.getMessage());
        BusinessException noSkills = assertThrows(BusinessException.class,
                () -> svc.createJob(admin, baseJob("t-js-ok"), List.of(), softwareMajor()),
                "空技能列表应拒绝发布资格");
        assertEquals("BIZ-002", noSkills.getErrorCode(), "空技能列表 BIZ-002");
        BusinessException noRequired = assertThrows(BusinessException.class,
                () -> svc.createJob(admin, baseJob("t-js-ok"), preferredSqlSkill(),
                        softwareMajor()),
                "无必需技能应拒绝发布资格");
        assertEquals("BIZ-002", noRequired.getErrorCode(), "无必需技能 BIZ-002");
        ValidationException weight = assertThrows(ValidationException.class,
                () -> svc.createJob(admin, baseJob("t-js-ok"),
                        List.of(new JobSkill(0L, javaSkill, "Java",
                                RequirementType.REQUIRED, 3, new BigDecimal("3.5"))),
                        softwareMajor()),
                        "权重超上界应拒绝");
        assertTrue(weight.getMessage().contains("1.0-3.0"), "权重文案: " + weight.getMessage());
        ValidationException level = assertThrows(ValidationException.class,
                () -> svc.createJob(admin, baseJob("t-js-ok"),
                        List.of(new JobSkill(0L, javaSkill, "Java",
                                RequirementType.REQUIRED, 0, new BigDecimal("2.0"))),
                        softwareMajor()),
                        "最低等级 0 应拒绝");
        assertTrue(level.getMessage().contains("技能等级须为 1-5"),
                "等级文案: " + level.getMessage());
        assertEquals(0, DbFixture.count("jobs", "WHERE title LIKE 't-js-ok%'"),
                "全部非法输入不应落库(夹具草稿 t-js-full/t-js-pref 不匹配本模式)");
    }

    // ------------------------------------------------------------ 发布

    @Test
    @Order(4)
    @DisplayName("publishJob:无必需技能 BIZ-002;发布成功 PUBLISHED+published_at+JOB_PUBLISH 审计")
    void publishFlowWithAudit() {
        JobService svc = jobService();
        BusinessException prefOnly = assertThrows(BusinessException.class,
                () -> svc.publishJob(adminSession(), draftPrefOnlyId),
                "仅优先技能的草稿不可发布");
        assertEquals("BIZ-002", prefOnly.getErrorCode(), "无必需技能发布 BIZ-002");
        assertTrue(prefOnly.getMessage().contains("请至少添加一个必需技能"),
                "BIZ-002 文案: " + prefOnly.getMessage());
        assertEquals("DRAFT", DbFixture.queryString(
                "SELECT status FROM jobs WHERE id = " + draftPrefOnlyId),
                "发布被拒后仍为 DRAFT");

        svc.publishJob(adminSession(), draftFullId);
        assertEquals("PUBLISHED", DbFixture.queryString(
                "SELECT status FROM jobs WHERE id = " + draftFullId), "发布后 PUBLISHED");
        assertEquals(1, DbFixture.queryLong(
                "SELECT published_at IS NOT NULL FROM jobs WHERE id = " + draftFullId),
                "发布时应写 published_at");
        assertJobAudit("JOB_PUBLISH", draftFullId, "t-js-full");

        BusinessException again = assertThrows(BusinessException.class,
                () -> svc.publishJob(adminSession(), draftFullId),
                "已发布岗位不可重复发布(状态机单向前行)");
        assertEquals("BIZ-003", again.getErrorCode(), "重复发布 BIZ-003");
        assertTrue(again.getMessage().contains("状态不允许"), "BIZ-003 文案: " + again.getMessage());

        ValidationException missing = assertThrows(ValidationException.class,
                () -> svc.publishJob(adminSession(), 999_999L), "不存在的岗位发布");
        assertTrue(missing.getMessage().contains("岗位不存在"),
                "缺失文案: " + missing.getMessage());
        assertAuth004(() -> svc.publishJob(teacherSession(), 999_999L), "老师发布岗位");
    }

    // ------------------------------------------------------------ 编辑(8.2 状态机)

    @Test
    @Order(5)
    @DisplayName("updateJob:DRAFT 可编辑且落库(全量替换技能/专业);PUBLISHED 编辑 BIZ-003 拒")
    void updateJobDraftEditableOnly() {
        JobService svc = jobService();
        // 8.2 状态机:仅 DRAFT 可编辑(AC-20);编辑后仍为 DRAFT。
        svc.updateJob(adminSession(), draftPrefOnlyId, baseJob("t-js-pref-edit"),
                requiredJavaSkill(), softwareMajor());
        assertEquals("t-js-pref-edit", DbFixture.queryString(
                "SELECT title FROM jobs WHERE id = " + draftPrefOnlyId),
                "DRAFT 编辑标题落库");
        assertEquals("DRAFT", DbFixture.queryString(
                "SELECT status FROM jobs WHERE id = " + draftPrefOnlyId),
                "编辑后仍为 DRAFT(状态不因编辑迁移)");
        assertEquals(1, DbFixture.count("job_skills", "WHERE job_id = " + draftPrefOnlyId),
                "技能列表全量替换为新的 REQUIRED Java 行");
        assertEquals(1, DbFixture.count("job_majors", "WHERE job_id = " + draftPrefOnlyId),
                "专业要求行随编辑全量替换");

        // 已发布岗位不可回改(8.2 单向前行;字节码核验:!= DRAFT 抛 BIZ-003)。
        BusinessException published = assertThrows(BusinessException.class,
                () -> svc.updateJob(adminSession(), draftFullId, baseJob("t-js-full-edit"),
                        requiredJavaSkill(), softwareMajor()),
                "PUBLISHED 岗位编辑被状态校验拒绝");
        assertEquals("BIZ-003", published.getErrorCode(), "PUBLISHED 编辑 BIZ-003");
        assertTrue(published.getMessage().contains("状态不允许"),
                "BIZ-003 文案: " + published.getMessage());
        assertEquals("t-js-full", DbFixture.queryString(
                "SELECT title FROM jobs WHERE id = " + draftFullId), "被拒编辑不落库");

        ValidationException missing = assertThrows(ValidationException.class,
                () -> svc.updateJob(adminSession(), 999_999L, baseJob("t-js-none"),
                        requiredJavaSkill(), softwareMajor()),
                "编辑不存在的岗位");
        assertTrue(missing.getMessage().contains("岗位不存在"),
                "缺失文案: " + missing.getMessage());
        assertAuth004(() -> svc.updateJob(studentSession(), draftFullId, baseJob("t-js-no"),
                requiredJavaSkill(), softwareMajor()), "学生编辑岗位");
    }

    // ------------------------------------------------------------ 归档(8.2 状态机)

    @Test
    @Order(6)
    @DisplayName("archiveJob:PUBLISHED → ARCHIVED 成功 + JOB_ARCHIVE 审计;DRAFT 归档 BIZ-003 拒")
    void archiveJobPublishedOnly() {
        JobService svc = jobService();
        // 8.2 状态机:仅 PUBLISHED 可归档(测试 4 已把 t-js-full 置为 PUBLISHED)。
        svc.archiveJob(adminSession(), draftFullId);
        assertEquals("ARCHIVED", DbFixture.queryString(
                "SELECT status FROM jobs WHERE id = " + draftFullId), "PUBLISHED 归档成功");
        assertJobAudit("JOB_ARCHIVE", draftFullId, "t-js-full");

        long draftId = svc.createJob(adminSession(), baseJob("t-js-arch"),
                requiredJavaSkill(), softwareMajor());
        BusinessException draft = assertThrows(BusinessException.class,
                () -> svc.archiveJob(adminSession(), draftId),
                "DRAFT 直接归档被状态校验拒绝(8.2 只允许 PUBLISHED → ARCHIVED)");
        assertEquals("BIZ-003", draft.getErrorCode(), "DRAFT 归档 BIZ-003");
        assertEquals("DRAFT", DbFixture.queryString(
                "SELECT status FROM jobs WHERE id = " + draftId), "被拒归档仍为 DRAFT");

        ValidationException missing = assertThrows(ValidationException.class,
                () -> svc.archiveJob(adminSession(), 999_999L), "归档不存在的岗位");
        assertTrue(missing.getMessage().contains("岗位不存在"),
                "缺失文案: " + missing.getMessage());
        assertAuth004(() -> svc.archiveJob(teacherSession(), 999_999L), "老师归档岗位");
    }

    // ------------------------------------------------------------ 删除(8.2 状态机)

    @Test
    @Order(7)
    @DisplayName("deleteJob:仅 DRAFT 可删(删除落库 + JOB_DELETE 审计);非 DRAFT 删除 BIZ-003 拒")
    void deleteJobOnlyDraftDeletable() {
        JobService svc = jobService();
        // 8.2 状态机:仅 DRAFT 可删(AC-20「DRAFT 可改可删」)。
        long draftId = svc.createJob(adminSession(), baseJob("t-js-del"),
                requiredJavaSkill(), softwareMajor());
        svc.deleteJob(adminSession(), draftId);
        assertEquals(0, DbFixture.count("jobs", "WHERE title = 't-js-del'"),
                "DRAFT 岗位删除落库");
        assertJobAudit("JOB_DELETE", draftId, "t-js-del");

        // 非 DRAFT(ARCHIVED,测试 6 已归档)删除被拒,行保留。
        BusinessException archived = assertThrows(BusinessException.class,
                () -> svc.deleteJob(adminSession(), draftFullId),
                "非 DRAFT(已归档)岗位删除被状态校验拒绝");
        assertEquals("BIZ-003", archived.getErrorCode(), "非 DRAFT 删除 BIZ-003");
        assertEquals(1, DbFixture.count("jobs", "WHERE id = " + draftFullId),
                "被拒删除不落库,岗位仍存在");

        ValidationException missing = assertThrows(ValidationException.class,
                () -> svc.deleteJob(adminSession(), 999_999L), "删除不存在的岗位");
        assertTrue(missing.getMessage().contains("岗位不存在"),
                "缺失文案: " + missing.getMessage());
        assertAuth004(() -> svc.deleteJob(studentSession(), 999_999L), "学生删除岗位");
    }

    // ------------------------------------------------------------ 详情可见性

    @Test
    @Order(8)
    @DisplayName("getJobDetail:已发布全员可见;DRAFT/ARCHIVED 仅管理员;不存在 VAL;未登录 AUTH-003")
    void getJobDetailVisibilityMatrix() {
        JobService svc = jobService();
        long publishedSeed = DbFixture.queryLong(
                "SELECT MIN(id) FROM jobs WHERE status = 'PUBLISHED' AND title NOT LIKE 't-js-%'");
        assertTrue(publishedSeed > 0, "种子应有已发布岗位(前置)");
        JobService.JobDetail detail = svc.getJobDetail(studentSession(), publishedSeed);
        assertEquals(publishedSeed, detail.job().id(), "学生可见已发布岗位详情");
        assertEquals(JobStatus.PUBLISHED, detail.job().status(), "详情岗位状态 PUBLISHED");
        assertEquals(DbFixture.queryString(
                        "SELECT c.name FROM jobs j JOIN job_categories c"
                                + " ON j.category_id = c.id WHERE j.id = " + publishedSeed),
                detail.categoryName(), "详情类别名联查一致");
        assertFalse(detail.skills().isEmpty(), "详情应带技能要求表");

        // DRAFT:学生不可见(文案同「岗位不存在」),管理员可见。
        ValidationException draftHidden = assertThrows(ValidationException.class,
                () -> svc.getJobDetail(studentSession(), draftPrefOnlyId),
                "学生不可见非发布岗位");
        assertTrue(draftHidden.getMessage().contains("岗位不存在"),
                "非发布岗位对学生等同不存在: " + draftHidden.getMessage());
        assertEquals(JobStatus.DRAFT, svc.getJobDetail(adminSession(), draftPrefOnlyId)
                .job().status(), "管理员可见 DRAFT 详情");

        // ARCHIVED:学生不可见,管理员可见(种子已归档岗位)。
        long archivedSeed = DbFixture.queryLong(
                "SELECT MIN(id) FROM jobs WHERE status = 'ARCHIVED'"
                        + " AND title NOT LIKE 't-js-%'");
        assertTrue(archivedSeed > 0, "种子应有已归档岗位(前置)");
        assertThrows(ValidationException.class,
                () -> svc.getJobDetail(studentSession(), archivedSeed),
                "学生不可见已归档岗位");
        assertEquals(JobStatus.ARCHIVED, svc.getJobDetail(adminSession(), archivedSeed)
                .job().status(), "管理员可见 ARCHIVED 详情");

        ValidationException missing = assertThrows(ValidationException.class,
                () -> svc.getJobDetail(studentSession(), 999_999L), "不存在岗位详情");
        assertTrue(missing.getMessage().contains("岗位不存在"),
                "缺失文案: " + missing.getMessage());
        assertAuth003(() -> svc.getJobDetail(null, publishedSeed), "未登录看详情");
    }

    // ------------------------------------------------------------ 列表搜索

    @Test
    @Order(9)
    @DisplayName("searchPublishedJobs:关键词/类别/城市/用工/办公过滤 + 排序 + 分页 + 非发布不可见")
    void searchPublishedJobsFiltersSortAndPagination() {
        JobService svc = jobService();
        Session student = studentSession();
        assertAuth003(() -> svc.searchPublishedJobs(null,
                searchOf(null, null, null, null, null, null, null, 1, 20)),
                "未登录搜索岗位");

        // 关键词:与同口径 SQL 联表计数一致;每行确实命中(标题或公司)。
        JobService.JobPage keyword = svc.searchPublishedJobs(student,
                searchOf("Java", null, null, null, null, null, null, 1, 50));
        long expectedKw = DbFixture.queryLong(
                "SELECT COUNT(*) FROM jobs WHERE status = 'PUBLISHED'"
                        + " AND (title LIKE '%Java%' OR company_name LIKE '%Java%'"
                        + " OR description LIKE '%Java%')");
        assertEquals(expectedKw, keyword.total(), "关键词过滤总数应与 SQL 口径一致");
        assertEquals((int) expectedKw, keyword.jobs().size(), "第一页应返回全部命中行");
        for (JobSummary row : keyword.jobs()) {
            assertTrue(row.title().contains("Java") || row.companyName().contains("Java"),
                    "每行应确实命中关键词: " + row.title());
        }

        // 类别过滤:每行类别一致,总数与 SQL 口径一致。
        JobService.JobPage byCategory = svc.searchPublishedJobs(student,
                searchOf(null, categoryId, null, null, null, null, null, 1, 100));
        for (JobSummary row : byCategory.jobs()) {
            assertEquals(categoryName, row.categoryName(), "类别过滤后每行类别一致");
        }
        assertEquals(DbFixture.queryLong("SELECT COUNT(*) FROM jobs"
                + " WHERE status = 'PUBLISHED' AND category_id = " + categoryId),
                byCategory.total(), "类别总数与 SQL 口径一致");

        // 城市过滤。
        JobService.JobPage byCity = svc.searchPublishedJobs(student,
                searchOf(null, null, "东莞", null, null, null, null, 1, 100));
        for (JobSummary row : byCity.jobs()) {
            assertEquals("东莞", row.city(), "城市过滤后每行城市一致");
        }

        // 用工类型过滤:INTERNSHIP 结果含 INTERNSHIP 或 BOTH。
        JobService.JobPage byEmployment = svc.searchPublishedJobs(student,
                searchOf(null, null, null, "INTERNSHIP", null, null, null, 1, 100));
        for (JobSummary row : byEmployment.jobs()) {
            assertTrue(row.employmentType() == EmploymentType.INTERNSHIP
                            || row.employmentType() == EmploymentType.BOTH,
                    "用工过滤含 BOTH: " + row.employmentType());
        }

        // 办公方式过滤。
        JobService.JobPage byWorkMode = svc.searchPublishedJobs(student,
                searchOf(null, null, null, null, "ONSITE", null, null, 1, 100));
        for (JobSummary row : byWorkMode.jobs()) {
            assertEquals(WorkMode.ONSITE, row.workMode(), "办公过滤后每行一致");
        }

        // 排序:白名单外字段拒绝(防 ORDER BY 注入);title 升序非递减。
        ValidationException badSort = assertThrows(ValidationException.class,
                () -> svc.searchPublishedJobs(student,
                        searchOf(null, null, null, null, null, "password; DROP", null, 1, 20)),
                "非法排序字段应拒绝");
        assertTrue(badSort.getMessage().contains("非法的排序字段"),
                "排序白名单文案: " + badSort.getMessage());
        JobService.JobPage sorted = svc.searchPublishedJobs(student,
                searchOf(null, null, null, null, null, "id", "desc", 1, 100));
        List<Long> idsDescending = new ArrayList<>();
        for (JobSummary row : sorted.jobs()) {
            idsDescending.add(row.id());
        }
        for (int i = 1; i < idsDescending.size(); i++) {
            assertTrue(idsDescending.get(i - 1) > idsDescending.get(i),
                    "id 降序应严格递减: " + idsDescending.get(i - 1) + " / "
                            + idsDescending.get(i));
        }

        // 分页:第一页行数 = min(total, pageSize),页字段回显,尾页行数正确。
        JobService.JobPage pageOne = svc.searchPublishedJobs(student,
                searchOf(null, null, null, null, null, null, null, 1, 3));
        assertEquals(3, pageOne.jobs().size(), "第一页应恰 3 行(总数远大于 3)");
        assertEquals(1, pageOne.page(), "页码回显");
        assertEquals(3, pageOne.pageSize(), "页大小回显");
        assertEquals(Math.max(1, (pageOne.total() + 2) / 3), pageOne.totalPages(),
                "总页数 = ceil(total/pageSize)");
        int lastPage = pageOne.totalPages();
        JobService.JobPage pageLast = svc.searchPublishedJobs(student,
                searchOf(null, null, null, null, null, null, null, lastPage, 3));
        int expectedLast = pageOne.total() - (lastPage - 1) * 3;
        assertEquals(expectedLast, pageLast.jobs().size(), "尾页行数 = total - (页-1)*size");
        JobService.JobPage beyond = svc.searchPublishedJobs(student,
                searchOf(null, null, null, null, null, null, null, lastPage + 5, 3));
        assertTrue(beyond.jobs().isEmpty(), "越尾页应空列表");
        assertEquals(pageOne.total(), beyond.total(), "越尾页 total 不变");

        // 非发布不可见:草稿岗位标题关键词命中 0。
        JobService.JobPage draftsHidden = svc.searchPublishedJobs(student,
                searchOf("t-js-pref", null, null, null, null, null, null, 1, 20));
        assertEquals(0, draftsHidden.total(), "草稿岗位不应进入学生搜索结果");
    }

    // ------------------------------------------------------------ 管理列表

    @Test
    @Order(10)
    @DisplayName("listAllForAdmin:含 DRAFT/ARCHIVED 全量;老师 AUTH-004;未登录 AUTH-003")
    void listAllForAdminIncludesAllStatuses() {
        JobService svc = jobService();
        List<JobSummary> all = svc.listAllForAdmin(adminSession());
        int totalJobs = (int) DbFixture.queryLong("SELECT COUNT(*) FROM jobs");
        assertEquals(totalJobs, all.size(), "管理列表应含全部状态岗位全量");
        Set<Long> ids = new HashSet<>();
        for (JobSummary row : all) {
            ids.add(row.id());
        }
        long seedDraft = DbFixture.queryLong(
                "SELECT MIN(id) FROM jobs WHERE status = 'DRAFT' AND title NOT LIKE 't-js-%'");
        long seedArchived = DbFixture.queryLong(
                "SELECT MIN(id) FROM jobs WHERE status = 'ARCHIVED' AND title NOT LIKE 't-js-%'");
        assertTrue(seedDraft > 0 && seedArchived > 0, "种子应含 DRAFT 与 ARCHIVED 岗位(前置)");
        assertTrue(ids.contains(seedDraft), "管理列表应含种子 DRAFT 岗位");
        assertTrue(ids.contains(seedArchived), "管理列表应含种子 ARCHIVED 岗位");
        assertAuth004(() -> svc.listAllForAdmin(teacherSession()), "老师看管理列表");
        assertAuth003(() -> svc.listAllForAdmin(null), "未登录看管理列表");
    }

    // ------------------------------------------------------------ 组装与会话

    private static JobService jobService() {
        ConnectionManager m = DbFixture.manager();
        return new JobService(new AccessService(new UserDao(m), new StudentDao(m)),
                new TransactionManager(m), new JobDao(m), new JobSkillDao(m),
                new JobMajorDao(m), new JobCategoryDao(m), new SkillDao(m),
                new AuditLogDao(m));
    }

    private static Session studentSession() {
        return new Session(studentUser, "t-jsstu", Role.STUDENT, "岗位学生");
    }

    private static Session teacherSession() {
        return new Session(teacherUser, "t-jstea", Role.ADVISOR, "岗位老师");
    }

    private static Session adminSession() {
        return new Session(adminUser, "t-jsadm", Role.ADMIN, "岗位管理员");
    }

    // ------------------------------------------------------------ 夹具数据工厂

    private static Job baseJob(String title) {
        return new Job(0L, title, categoryId, "量桥科技", "东莞", 4000, 6000,
                EducationRequirement.BACHELOR, 2026, 2028,
                "t-js 岗位描述(测试自建)", "t-js 职责描述(测试自建)",
                EmploymentType.INTERNSHIP, WorkMode.ONSITE, JobStatus.DRAFT, null, null);
    }

    private static Job jobOf(String title, String city, int salaryMin, int salaryMax,
                             EducationRequirement education, Integer yearMin, Integer yearMax,
                             EmploymentType employment, WorkMode workMode) {
        return new Job(0L, title, categoryId, "量桥科技", city, salaryMin, salaryMax,
                education, yearMin, yearMax, "t-js 岗位描述(测试自建)",
                "t-js 职责描述(测试自建)", employment, workMode,
                JobStatus.DRAFT, null, null);
    }

    private static List<JobSkill> requiredJavaSkill() {
        return List.of(new JobSkill(0L, javaSkill, "Java",
                RequirementType.REQUIRED, 3, new BigDecimal("2.0")));
    }

    private static List<JobSkill> preferredSqlSkill() {
        return List.of(new JobSkill(0L, sqlSkill, "SQL",
                RequirementType.PREFERRED, 2, new BigDecimal("1.0")));
    }

    private static List<JobMajor> softwareMajor() {
        return List.of(new JobMajor(0L, majorId, "软件工程", "计算机类",
                RequirementType.REQUIRED));
    }

    private static JobDao.JobSearch searchOf(String keyword, Long categoryId, String city,
                                              String employmentType, String workMode,
                                              String sortField, String sortDir,
                                              int page, int pageSize) {
        return new JobDao.JobSearch(keyword, categoryId, city, employmentType, workMode,
                sortField, sortDir, page, pageSize);
    }

    // ------------------------------------------------------------ 断言助手

    private static void assertJobAudit(String action, long jobId, String jobTitle) {
        String detail = DbFixture.queryString(
                "SELECT detail FROM audit_logs WHERE action = '" + action
                        + "' AND entity_id = " + jobId + " ORDER BY id DESC LIMIT 1");
        assertNotNull(detail, "应存在 " + action + " 审计行");
        Map<String, Object> map = JsonUtils.readMap(detail);
        assertEquals("t-jsadm", map.get("operator"), "审计 detail.operator");
        assertEquals(jobTitle, map.get("jobTitle"), "审计 detail.jobTitle");
    }

    private static void assertAuth003(Runnable action, String label) {
        SkillMatchException ex = assertThrows(SkillMatchException.class,
                action::run, label + " 未登录");
        assertEquals("AUTH-003", ex.getErrorCode(), label + " 错误码 AUTH-003");
    }

    private static void assertAuth004(Runnable action, String label) {
        AuthorizationException ex = assertThrows(AuthorizationException.class,
                action::run, label + " 功能级拒绝");
        assertEquals("AUTH-004", ex.getErrorCode(), label + " 错误码 AUTH-004");
        assertTrue(ex.getMessage().contains("没有权限"), "AUTH-004 文案: " + ex.getMessage());
    }
}