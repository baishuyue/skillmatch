package com.dgut.skillmatch.service;

import com.dgut.skillmatch.DbFixture;
import com.dgut.skillmatch.database.ConnectionManager;
import com.dgut.skillmatch.database.TransactionManager;
import com.dgut.skillmatch.exception.AuthorizationException;
import com.dgut.skillmatch.exception.ValidationException;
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
import com.dgut.skillmatch.repository.ProjectDao;
import com.dgut.skillmatch.repository.ResumeAnalysisDao;
import com.dgut.skillmatch.repository.SkillDao;
import com.dgut.skillmatch.repository.StudentDao;
import com.dgut.skillmatch.repository.StudentSkillDao;
import com.dgut.skillmatch.repository.UserDao;
import com.dgut.skillmatch.util.JsonUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P8-D 简历诊断服务集成测试(§2.3-§2.12):
 * - 学生本人:诊断成功(0-100 分/六维/建议 3-5 条/改写示例/脱敏预览),
 *   落库只存哈希+脱敏文本+分数+JSON 建议,本人操作无审计、无大模型调用;
 * - 输入校验:字数 100-5000(非空白字符)、岗位必须已发布;
 * - 老师只读:诊断/删除 AUTH-004,经学生工作区查看历史时写
 *   RESUME_ANALYSIS_ACCESS 审计(detail.action=LIST_HISTORY);
 * - 删除:本人或管理员可删,管理员删他人记录写 DELETE 审计;
 *   学生删他人记录 AUTH-005;管理员代发诊断写 ANALYZE 审计。
 */
class ResumeAnalysisServiceTest {

    private static final String RESUME_TEXT = "子阵生,学号 202442339201,手机 13912345678,"
            + "邮箱 zhangsan@example.com。\n"
            + "教育经历\n"
            + "2023.09-2027.06 广东工业大学 计算机科学与技术 本科\n"
            + "项目经历\n"
            + "校园二手交易平台:独立设计并实现 12 个 RESTful 接口,使用 Spring Boot、"
            + "MySQL 与 Redis,把查询响应时间从 800ms 缩短至 220ms。\n"
            + "设备管理系统:负责后端接口联调。\n"
            + "实习经历\n"
            + "2025.07-2025.09 星图科技 后端开发实习生:参与订单模块重构,"
            + "用消息队列解耦,单元测试覆盖率提升至 85%。\n"
            + "专业技能\n"
            + "熟悉 Java、MySQL、Spring Boot、Redis 与消息队列,了解 Git 与 Linux。\n"
            + "证书荣誉\n"
            + "大学英语六级、蓝桥杯省一等奖。\n"
            + "自我评价\n"
            + "学习能力强,能快速上手新技术;熟悉团队协作与文档撰写,"
            + "曾在课程项目中担任组长,带领五人小组按时交付。";

    private static long studentUser;
    private static long studentId;
    private static long otherUser;
    private static long otherId;
    private static long teacherUser;
    private static long adminUser;
    private static long j01Id;

    @BeforeAll
    static void seedFixture() {
        DbFixture.wipeTestRows();
        cleanLeftoverTestJobs();
        studentUser = DbFixture.insertTestUser("t-rastu", Role.STUDENT, "子阵生");
        studentId = DbFixture.insertTestStudent(studentUser, "202442339201",
                "子阵生", true);
        otherUser = DbFixture.insertTestUser("t-rastu2", Role.STUDENT, "子阵生二");
        otherId = DbFixture.insertTestStudent(otherUser, "202442339202",
                "子阵生二", true);
        teacherUser = DbFixture.insertTestUser("t-ratea", Role.ADVISOR, "子阵师");
        adminUser = DbFixture.insertTestUser("t-raadmin", Role.ADMIN, "子阵管");
        j01Id = DbFixture.queryLong(
                "SELECT id FROM jobs WHERE title = 'Java 后端开发实习生' LIMIT 1");
    }

    @AfterAll
    static void cleanUp() {
        cleanLeftoverTestJobs();
        DbFixture.wipeTestRows();
    }

    // ------------------------------------------------------------ 用例

    @Test
    @DisplayName("学生本人诊断:六维+建议+改写+脱敏预览,0 审计 0 大模型调用,只存哈希与脱敏文本")
    void studentOwnAnalyzeSuccess() {
        ResumeAnalysisService svc = service();
        long auditsBefore = resumeAccessAudits();
        long llmLogsBefore = DbFixture.count("llm_logs", "");

        ResumeAnalysisService.AnalysisOutcome outcome =
                svc.analyze(studentSession(), studentId, j01Id, RESUME_TEXT);

        assertTrue(outcome.score() >= 0 && outcome.score() <= 100, "总分在 [0,100]");
        assertEquals("Java 后端开发实习生", outcome.jobTitle());
        assertTrue(outcome.missingKeywords().isEmpty(),
                "简历覆盖 J01 全部必需/优先关键词(含消息队列别名)");
        assertEquals(3, outcome.suggestions().size(), "无缺失关键词 → 恰好 3 条维度建议");
        assertEquals(6, outcome.dimensionValues().size(), "六维雷达值");
        for (double dim : outcome.dimensionValues()) {
            assertTrue(dim >= 0 && dim <= 1, "六维归一值在 [0,1]");
        }
        assertEquals("设备管理系统:负责后端接口联调", outcome.rewriteOriginal(),
                "原句取第一条缺数字的项目段落");
        assertFalse(outcome.rewriteExample().contains("Java"), "岗位要求不能冒充项目用过的技术");
        assertFalse(outcome.rewriteExample().contains("800ms"), "另一段经历的指标不能移植到选中原句");
        assertTrue(outcome.rewriteExample().contains("记录"), "鼓励补充本人可核对的证据");
        assertTrue(outcome.redactedPreview().contains("[NAME]"), "预览含档案姓名占位");
        assertTrue(outcome.redactedPreview().contains("[PHONE]"), "预览含手机占位");
        assertTrue(outcome.redactedPreview().contains("[STUDENT_NO]"), "预览含学号占位");
        assertFalse(outcome.redactedPreview().contains("13912345678"), "预览无原始手机号");

        // 落库口径:哈希(64 位十六进制,原文哈希)+ 脱敏文本 + 分数。
        String hash = DbFixture.queryString(
                "SELECT resume_hash FROM resume_analyses WHERE id = " + outcome.analysisId());
        assertTrue(hash.matches("[0-9a-f]{64}"), "SHA-256 十六进制 64 位");
        assertEquals(sha256Hex(RESUME_TEXT), hash, "哈希对象是简历原文(原文不保存)");
        String stored = DbFixture.queryString(
                "SELECT resume_text_redacted FROM resume_analyses WHERE id = "
                        + outcome.analysisId());
        assertTrue(stored.contains("[PHONE]"), "库内脱敏文本含手机占位");
        assertTrue(stored.contains("[EMAIL]"), "库内脱敏文本含邮箱占位");
        assertFalse(stored.contains("13912345678"), "库内不含原始手机号");
        double storedScore = Double.parseDouble(DbFixture.queryString(
                "SELECT score FROM resume_analyses WHERE id = " + outcome.analysisId()));
        assertEquals(outcome.score(), storedScore, 1e-9, "库内分数与返回一致");
        assertEquals(studentUser, DbFixture.queryLong(
                        "SELECT user_id FROM resume_analyses WHERE id = " + outcome.analysisId()),
                "行归属本人用户");

        assertEquals(auditsBefore, resumeAccessAudits(), "本人诊断不写 RESUME_ANALYSIS_ACCESS 审计");
        assertEquals(llmLogsBefore, DbFixture.count("llm_logs", ""),
                "诊断不调用大模型(llm_logs 无增量)");
    }

    @Test
    @DisplayName("历史查看:本人列表正常;老师经工作区查看写 LIST_HISTORY 审计")
    void historyListingAndAdvisorAudit() {
        ResumeAnalysisService svc = service();
        svc.analyze(studentSession(), studentId, j01Id, RESUME_TEXT);

        var ownRows = svc.listHistory(studentSession(), studentId);
        assertFalse(ownRows.isEmpty(), "本人可见自己的诊断记录");
        assertEquals("Java 后端开发实习生", ownRows.get(0).jobTitle(),
                "最新在前,首行即本测试刚创建的诊断");

        long teacherBefore = DbFixture.count("audit_logs",
                "WHERE action = 'RESUME_ANALYSIS_ACCESS' AND user_id = " + teacherUser);
        var advisorRows = svc.listHistory(teacherSession(), studentId);
        assertEquals(ownRows.size(), advisorRows.size(), "老师经学生工作区看到相同历史");
        assertEquals(teacherBefore + 1, DbFixture.count("audit_logs",
                        "WHERE action = 'RESUME_ANALYSIS_ACCESS' AND user_id = " + teacherUser),
                "老师查看历史写一条审计");
        String detail = DbFixture.queryString(
                "SELECT detail FROM audit_logs WHERE action = 'RESUME_ANALYSIS_ACCESS'"
                        + " AND user_id = " + teacherUser + " ORDER BY id DESC LIMIT 1");
        Map<String, Object> map = JsonUtils.readMap(detail);
        assertEquals("LIST_HISTORY", map.get("action"), "detail.action=LIST_HISTORY");
        assertEquals("ADVISOR", map.get("operatorRole"), "操作者角色进 detail");
        assertEquals(studentId, ((Number) map.get("studentId")).longValue(),
                "目标学生进 detail");
    }

    @Test
    @DisplayName("未授权老师(share=0)不能查看历史:AUTH-005,不写审计")
    void advisorWithoutShareRejected() {
        ResumeAnalysisService svc = service();
        long thirdUser = DbFixture.insertTestUser("t-rastu3", Role.STUDENT, "子阵生三");
        long thirdId = DbFixture.insertTestStudent(thirdUser, "202442339203",
                "子阵生三", false);
        long teacherBefore = DbFixture.count("audit_logs",
                "WHERE action = 'RESUME_ANALYSIS_ACCESS' AND user_id = " + teacherUser);

        AuthorizationException ex = assertThrows(AuthorizationException.class,
                () -> svc.listHistory(teacherSession(), thirdId),
                "未授权老师查看历史应拒绝");
        assertEquals("AUTH-005", ex.getErrorCode());
        assertEquals(teacherBefore, DbFixture.count("audit_logs",
                        "WHERE action = 'RESUME_ANALYSIS_ACCESS' AND user_id = " + teacherUser),
                "拒绝路径不写审计");
    }

    @Test
    @DisplayName("字数边界:<100 或 >5000(非空白字符)拒绝,不落库")
    void textLengthBounds() {
        ResumeAnalysisService svc = service();
        long rowsBefore = DbFixture.count("resume_analyses", "");

        ValidationException tooShort = assertThrows(ValidationException.class,
                () -> svc.analyze(studentSession(), studentId, j01Id, "太短的简历"));
        assertTrue(tooShort.getMessage().contains("100"), "提示字数下限");
        ValidationException tooLong = assertThrows(ValidationException.class,
                () -> svc.analyze(studentSession(), studentId, j01Id, "字".repeat(5001)));
        assertTrue(tooLong.getMessage().contains("5000"), "提示字数上限");
        assertEquals(rowsBefore, DbFixture.count("resume_analyses", ""), "拒绝不落库");
    }

    @Test
    @DisplayName("岗位校验:不存在或未发布(DRAFT)拒绝")
    void jobMustExistAndBePublished() {
        ResumeAnalysisService svc = service();
        assertThrows(ValidationException.class,
                () -> svc.analyze(studentSession(), studentId, 999_999_999L, RESUME_TEXT),
                "岗位不存在");

        long draftJobId = insertDraftTestJob("t-ra-draft");
        ValidationException draft = assertThrows(ValidationException.class,
                () -> svc.analyze(studentSession(), studentId, draftJobId, RESUME_TEXT),
                "草稿岗位不能诊断");
        assertTrue(draft.getMessage().contains("未发布"), "文案提示未发布");
    }

    @Test
    @DisplayName("老师只读:诊断 AUTH-004、删除 AUTH-004")
    void advisorCannotAnalyzeOrDelete() {
        ResumeAnalysisService svc = service();
        svc.analyze(studentSession(), studentId, j01Id, RESUME_TEXT);
        long rowId = latestAnalysisOf(studentId);
        AuthorizationException analyze = assertThrows(AuthorizationException.class,
                () -> svc.analyze(teacherSession(), studentId, j01Id, RESUME_TEXT),
                "老师不能代发诊断");
        assertEquals("AUTH-004", analyze.getErrorCode());

        AuthorizationException delete = assertThrows(AuthorizationException.class,
                () -> svc.delete(teacherSession(), rowId), "老师不能删除诊断记录");
        assertEquals("AUTH-004", delete.getErrorCode());
    }

    @Test
    @DisplayName("管理员代发诊断:成功并写 ANALYZE 审计(行归属管理员)")
    void adminAnalyzeAudited() {
        ResumeAnalysisService svc = service();
        long adminBefore = DbFixture.count("audit_logs",
                "WHERE action = 'RESUME_ANALYSIS_ACCESS' AND user_id = " + adminUser);

        ResumeAnalysisService.AnalysisOutcome outcome =
                svc.analyze(adminSession(), studentId, j01Id, RESUME_TEXT);

        assertTrue(outcome.score() >= 0 && outcome.score() <= 100);
        assertEquals(adminUser, DbFixture.queryLong(
                        "SELECT user_id FROM resume_analyses WHERE id = " + outcome.analysisId()),
                "管理员代发的行归属管理员用户");
        assertEquals(adminBefore + 1, DbFixture.count("audit_logs",
                        "WHERE action = 'RESUME_ANALYSIS_ACCESS' AND user_id = " + adminUser),
                "管理员代发写一条审计");
        String detail = DbFixture.queryString(
                "SELECT detail FROM audit_logs WHERE action = 'RESUME_ANALYSIS_ACCESS'"
                        + " AND user_id = " + adminUser + " ORDER BY id DESC LIMIT 1");
        Map<String, Object> map = JsonUtils.readMap(detail);
        assertEquals("ANALYZE", map.get("action"), "detail.action=ANALYZE");
        assertEquals(studentId, ((Number) map.get("studentId")).longValue());
    }

    @Test
    @DisplayName("删除:学生删他人 AUTH-005;管理员删他人成功并写 DELETE 审计;本人删除无审计")
    void deletePermissions() {
        ResumeAnalysisService svc = service();
        long otherRowId = svc.analyze(otherSession(), otherId, j01Id, RESUME_TEXT)
                .analysisId();
        long studentBefore = DbFixture.count("audit_logs",
                "WHERE action = 'RESUME_ANALYSIS_ACCESS' AND user_id = " + studentUser);

        AuthorizationException denied = assertThrows(AuthorizationException.class,
                () -> svc.delete(studentSession(), otherRowId), "学生不能删他人记录");
        assertEquals("AUTH-005", denied.getErrorCode());
        assertEquals(1, DbFixture.count("resume_analyses", "WHERE id = " + otherRowId),
                "拒绝后他人记录仍在");

        long adminBefore = DbFixture.count("audit_logs",
                "WHERE action = 'RESUME_ANALYSIS_ACCESS' AND user_id = " + adminUser);
        svc.delete(adminSession(), otherRowId);
        assertEquals(0, DbFixture.count("resume_analyses", "WHERE id = " + otherRowId),
                "管理员删除后记录消失");
        assertEquals(adminBefore + 1, DbFixture.count("audit_logs",
                        "WHERE action = 'RESUME_ANALYSIS_ACCESS' AND user_id = " + adminUser),
                "管理员删他人记录写一条审计");
        String detail = DbFixture.queryString(
                "SELECT detail FROM audit_logs WHERE action = 'RESUME_ANALYSIS_ACCESS'"
                        + " AND user_id = " + adminUser + " ORDER BY id DESC LIMIT 1");
        Map<String, Object> map = JsonUtils.readMap(detail);
        assertEquals("DELETE", map.get("action"), "detail.action=DELETE");
        assertEquals(otherId, ((Number) map.get("studentId")).longValue());

        long ownRowId = svc.analyze(studentSession(), studentId, j01Id, RESUME_TEXT)
                .analysisId();
        svc.delete(studentSession(), ownRowId);
        assertEquals(0, DbFixture.count("resume_analyses", "WHERE id = " + ownRowId),
                "本人删除后记录消失");
        assertEquals(studentBefore, DbFixture.count("audit_logs",
                        "WHERE action = 'RESUME_ANALYSIS_ACCESS' AND user_id = " + studentUser),
                "本人删除不写审计");
    }

    @Test
    @DisplayName("D-01 回归:管理员代发的记录学生本人可删(归属按 student_id 判定)")
    void studentCanDeleteAdminProxiedAnalysis() {
        ResumeAnalysisService svc = service();
        long proxiedRowId = svc.analyze(adminSession(), studentId, j01Id, RESUME_TEXT)
                .analysisId();
        assertEquals(adminUser, DbFixture.queryLong(
                "SELECT user_id FROM resume_analyses WHERE id = " + proxiedRowId),
                "前置:管理员代发行的 user_id 是管理员");
        assertEquals(studentId, DbFixture.queryLong(
                "SELECT student_id FROM resume_analyses WHERE id = " + proxiedRowId),
                "前置:student_id 是学生本人");
        long studentBefore = DbFixture.count("audit_logs",
                "WHERE action = 'RESUME_ANALYSIS_ACCESS' AND user_id = " + studentUser);

        svc.delete(studentSession(), proxiedRowId);

        assertEquals(0, DbFixture.count("resume_analyses", "WHERE id = " + proxiedRowId),
                "归属按诊断对象学生判定:学生可删管理员代发的本人记录(D-01)");
        assertEquals(studentBefore, DbFixture.count("audit_logs",
                "WHERE action = 'RESUME_ANALYSIS_ACCESS' AND user_id = " + studentUser),
                "本人删除不写审计(口径不变)");
    }

    // ------------------------------------------------------------ 夹具助手

    private static ResumeAnalysisService service() {
        ConnectionManager m = DbFixture.manager();
        return new ResumeAnalysisService(
                new AccessService(new UserDao(m), new StudentDao(m)),
                new TransactionManager(m),
                new StudentDao(m), new MajorDao(m), new StudentSkillDao(m),
                new ProjectDao(m), new ExperienceDao(m), new CertificateDao(m),
                new CareerPreferenceDao(m), new JobDao(m), new JobSkillDao(m),
                new JobMajorDao(m), new JobCategoryDao(m), new SkillDao(m),
                new ResumeAnalysisDao(m), new AuditLogDao(m));
    }

    private static Session studentSession() {
        return new Session(studentUser, "t-rastu", Role.STUDENT, "子阵生");
    }

    private static Session otherSession() {
        return new Session(otherUser, "t-rastu2", Role.STUDENT, "子阵生二");
    }

    private static Session teacherSession() {
        return new Session(teacherUser, "t-ratea", Role.ADVISOR, "子阵师");
    }

    private static Session adminSession() {
        return new Session(adminUser, "t-raadmin", Role.ADMIN, "子阵管");
    }

    private static long resumeAccessAudits() {
        return DbFixture.count("audit_logs", "WHERE action = 'RESUME_ANALYSIS_ACCESS'");
    }

    private static long latestAnalysisOf(long studentId) {
        return DbFixture.queryLong(
                "SELECT id FROM resume_analyses WHERE student_id = " + studentId
                        + " ORDER BY id DESC LIMIT 1");
    }

    /** 测试草稿岗位(t-ra- 前缀,@AfterAll 清理)。 */
    private static long insertDraftTestJob(String title) {
        long categoryId = DbFixture.queryLong(
                "SELECT id FROM job_categories WHERE name = '后端开发' LIMIT 1");
        return DbFixture.manager().withConn(conn -> {
            DbFixture.guard(conn);
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO jobs (title, category_id, company_name, city, salary_min,"
                            + " salary_max, education_requirement, graduation_year_min,"
                            + " graduation_year_max, description, responsibilities,"
                            + " employment_type, work_mode, status, source)"
                            + " VALUES (?, ?, '测试公司', '东莞', 4000, 6000,"
                            + " 'BACHELOR', 2026, 2028, 't-ra 岗位描述(测试自建)',"
                            + " 't-ra 职责描述(测试自建)', 'INTERNSHIP', 'ONSITE',"
                            + " 'DRAFT', 't-ra')",
                    Statement.RETURN_GENERATED_KEYS)) {
                ps.setString(1, title);
                ps.setLong(2, categoryId);
                ps.executeUpdate();
                try (var keys = ps.getGeneratedKeys()) {
                    keys.next();
                    return keys.getLong(1);
                }
            }
        });
    }

    private static void cleanLeftoverTestJobs() {
        DbFixture.manager().withConn(conn -> {
            DbFixture.guard(conn);
            try (Statement st = conn.createStatement()) {
                st.executeUpdate("DELETE FROM jobs WHERE title LIKE 't-ra-%'");
                return null;
            }
        });
    }

    private static String sha256Hex(String raw) {
        try {
            java.security.MessageDigest digest =
                    java.security.MessageDigest.getInstance("SHA-256");
            return java.util.HexFormat.of().formatHex(
                    digest.digest(raw.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }
}