package com.dgut.skillmatch.qa;

import com.dgut.skillmatch.DbFixture;
import com.dgut.skillmatch.database.ConnectionManager;
import com.dgut.skillmatch.database.SchemaInitializer;
import com.dgut.skillmatch.database.TransactionManager;
import com.dgut.skillmatch.exception.AuthorizationException;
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
import com.dgut.skillmatch.service.CompetitivenessService;
import com.dgut.skillmatch.service.JobCompetitionService;
import com.dgut.skillmatch.service.ResumeAnalysisService;
import com.dgut.skillmatch.service.Session;
import com.dgut.skillmatch.util.JsonUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P8-D QA 对抗验收(集成层):E 权限/审计矩阵 + D 库内黄金口径复算 + F 幂等。
 *
 * <p>关键越权用例独立复现:学生 A 访问学生 B 的诊断/历史/竞争力 → AUTH-005;
 * 老师 share=0 拒绝、share=1 写 COMPETITIVENESS_ACCESS 审计;老师只读不可删;
 * 张三对 J01 的覆盖率 8/8.5 与池 123/124 用独立 SQL+手写公式复算;
 * SchemaInitializer 幂等两连跑;审计 detail 只含元数据无 PII。
 */
class P8dQaAdversarialServiceTest {

    /** QA 简历样本(含五类真实 PII 形态,>=100 字,与开发样本不同)。 */
    private static final String QA_RESUME = String.join("\n",
            "教育经历",
            "2023.09-2027.06 广东工业大学 计算机科学与技术 本科",
            "项目经历",
            "物流调度平台:设计并实现 10 个接口,使用 Spring Boot 与 MySQL,"
                    + "把调度耗时从 900ms 缩短至 300ms",
            "实习经历",
            "2025.06-2025.09 星图科技 后端实习生:参与消息中间件改造,"
                    + "覆盖率提升至 80%",
            "专业技能",
            "Java、MySQL、Spring Boot、消息队列、Redis、Git",
            "证书荣誉",
            "大学英语四级",
            "自我评价",
            "联系邮箱 qianjia@example.com,手机 13812345678,"
                    + "身份证 441323200001011234,我是钱甲,学号 202442339901,"
                    + "做事踏实,能快速上手新技术");

    private static long studentAUser;
    private static long studentAId;
    private static long studentBUser;
    private static long studentBId;
    private static long studentCId;
    private static long teacherUser;
    private static long adminUser;
    private static long zhangsanUser;
    private static long zhangsanId;
    private static long j01Id;

    @BeforeAll
    static void seedFixture() {
        DbFixture.wipeTestRows();
        studentAUser = DbFixture.insertTestUser("t-p8dqa-a", Role.STUDENT, "钱甲");
        studentAId = DbFixture.insertTestStudent(studentAUser, "202442339901",
                "钱甲", true);
        studentBUser = DbFixture.insertTestUser("t-p8dqa-b", Role.STUDENT, "孙乙");
        studentBId = DbFixture.insertTestStudent(studentBUser, "202442339902",
                "孙乙", true);
        long studentCUser = DbFixture.insertTestUser("t-p8dqa-c", Role.STUDENT, "李丙");
        studentCId = DbFixture.insertTestStudent(studentCUser, "202442339903",
                "李丙", false);
        teacherUser = DbFixture.insertTestUser("t-p8dqa-tea", Role.ADVISOR, "周师");
        adminUser = DbFixture.insertTestUser("t-p8dqa-adm", Role.ADMIN, "吴管");
        zhangsanUser = DbFixture.queryLong(
                "SELECT user_id FROM students WHERE student_no = '202442330101'");
        zhangsanId = DbFixture.queryLong(
                "SELECT id FROM students WHERE student_no = '202442330101'");
        j01Id = DbFixture.queryLong(
                "SELECT id FROM jobs WHERE title = 'Java 后端开发实习生' LIMIT 1");
    }

    @AfterAll
    static void cleanUp() {
        DbFixture.wipeTestRows();
    }

    // ------------------------------------------------------------- E 越权矩阵

    @Test
    @DisplayName("E:学生 A 访问学生 B 的诊断/历史/竞争力 → 全部 AUTH-005(关键越权)")
    void studentACannotAccessStudentBData() {
        ResumeAnalysisService ra = resumeAnalysisService();
        CompetitivenessService comp = competitivenessService();

        AuthorizationException analyzeDenied = assertThrows(AuthorizationException.class,
                () -> ra.analyze(sessionOf(studentAUser, Role.STUDENT, "钱甲"),
                        studentBId, j01Id, QA_RESUME),
                "学生 A 不能代学生 B 发诊断");
        assertEquals("AUTH-005", analyzeDenied.getErrorCode());

        AuthorizationException historyDenied = assertThrows(AuthorizationException.class,
                () -> ra.listHistory(sessionOf(studentAUser, Role.STUDENT, "钱甲"), studentBId),
                "学生 A 不能看学生 B 的诊断历史");
        assertEquals("AUTH-005", historyDenied.getErrorCode());

        AuthorizationException compDenied = assertThrows(AuthorizationException.class,
                () -> comp.analyze(sessionOf(studentAUser, Role.STUDENT, "钱甲"),
                        studentBId, j01Id, null),
                "学生 A 不能分析学生 B 的竞争力");
        assertEquals("AUTH-005", compDenied.getErrorCode());

        long audits = DbFixture.count("audit_logs", "WHERE user_id = " + studentAUser);
        assertEquals(0, audits, "越权拒绝路径零审计写入");
    }

    @Test
    @DisplayName("E:老师 share=0 拒绝无审计;share=1 只读竞争力成功并写 ANALYZE 审计")
    void advisorShareFlagGatesCompetitivenessWithAudit() {
        CompetitivenessService svc = competitivenessService();
        Session teacher = sessionOf(teacherUser, Role.ADVISOR, "周师");

        // share=0(学生 C)→ AUTH-005,不写审计。
        long teacherAudits = DbFixture.count("audit_logs",
                "WHERE action = 'COMPETITIVENESS_ACCESS' AND user_id = " + teacherUser);
        AuthorizationException denied = assertThrows(AuthorizationException.class,
                () -> svc.analyze(teacher, studentCId, j01Id, null),
                "未授权学生(share=0)的竞争力不可看");
        assertEquals("AUTH-005", denied.getErrorCode());
        assertEquals(teacherAudits, DbFixture.count("audit_logs",
                        "WHERE action = 'COMPETITIVENESS_ACCESS' AND user_id = " + teacherUser),
                "share=0 拒绝路径零审计");

        // share=1(学生 B)→ 成功 + 同事务写审计 detail.action=ANALYZE。
        CompetitivenessService.CompetitivenessResult result =
                svc.analyze(teacher, studentBId, j01Id, null);
        assertNotNull(result, "老师经学生工作区(share=1)可只读分析竞争力");
        assertEquals(teacherAudits + 1, DbFixture.count("audit_logs",
                        "WHERE action = 'COMPETITIVENESS_ACCESS' AND user_id = " + teacherUser),
                "老师分析写一条 COMPETITIVENESS_ACCESS");
        String detail = DbFixture.queryString(
                "SELECT detail FROM audit_logs WHERE action = 'COMPETITIVENESS_ACCESS'"
                        + " AND user_id = " + teacherUser + " ORDER BY id DESC LIMIT 1");
        Map<String, Object> map = JsonUtils.readMap(detail);
        assertEquals("ANALYZE", map.get("action"), "detail.action=ANALYZE");
        assertEquals(studentBId, ((Number) map.get("studentId")).longValue(),
                "审计目标学生进 detail");
    }

    @Test
    @DisplayName("E:学生本人竞争力零审计;老师只读诊断历史写 LIST_HISTORY 审计")
    void studentOwnAnalysisNoAuditTeacherListHistoryAudited() {
        CompetitivenessService comp = competitivenessService();
        ResumeAnalysisService ra = resumeAnalysisService();
        Session studentA = sessionOf(studentAUser, Role.STUDENT, "钱甲");

        long ownAudits = DbFixture.count("audit_logs", "WHERE user_id = " + studentAUser);
        CompetitivenessService.CompetitivenessResult own =
                comp.analyze(studentA, studentAId, j01Id, null);
        assertNotNull(own, "本人可分析竞争力");
        assertEquals(ownAudits, DbFixture.count("audit_logs", "WHERE user_id = " + studentAUser),
                "学生本人分析零审计");

        ra.analyze(studentA, studentAId, j01Id, QA_RESUME);
        assertEquals(ownAudits, DbFixture.count("audit_logs", "WHERE user_id = " + studentAUser),
                "学生本人诊断零审计(老师/管理员才写)");

        long teacherAudits = DbFixture.count("audit_logs",
                "WHERE action = 'RESUME_ANALYSIS_ACCESS' AND user_id = " + teacherUser);
        List<ResumeAnalysisDao.ResumeAnalysisRow> history =
                ra.listHistory(sessionOf(teacherUser, Role.ADVISOR, "周师"), studentAId);
        assertFalse(history.isEmpty(), "老师(share=1)可看学生 A 的诊断历史");
        assertEquals(teacherAudits + 1, DbFixture.count("audit_logs",
                        "WHERE action = 'RESUME_ANALYSIS_ACCESS' AND user_id = " + teacherUser),
                "老师看历史写一条审计");
        String detail = DbFixture.queryString(
                "SELECT detail FROM audit_logs WHERE action = 'RESUME_ANALYSIS_ACCESS'"
                        + " AND user_id = " + teacherUser + " ORDER BY id DESC LIMIT 1");
        assertEquals("LIST_HISTORY", JsonUtils.readMap(detail).get("action"),
                "detail.action=LIST_HISTORY");
    }

    @Test
    @DisplayName("E:老师删学生诊断记录 AUTH-004;管理员删他人写 DELETE 审计;本人删除无审计")
    void deleteMatrixTeacherDeniedAdminAuditedOwnSilent() {
        ResumeAnalysisService ra = resumeAnalysisService();
        Session studentA = sessionOf(studentAUser, Role.STUDENT, "钱甲");
        Session teacher = sessionOf(teacherUser, Role.ADVISOR, "周师");
        Session admin = sessionOf(adminUser, Role.ADMIN, "吴管");

        long rowId = ra.analyze(sessionOf(studentBUser, Role.STUDENT, "孙乙"),
                studentBId, j01Id, QA_RESUME).analysisId();

        AuthorizationException teacherDenied = assertThrows(AuthorizationException.class,
                () -> ra.delete(teacher, rowId), "老师只读,不可删学生诊断记录");
        assertEquals("AUTH-004", teacherDenied.getErrorCode(), "老师被角色挡(AUTH-004)");
        assertEquals(1, DbFixture.count("resume_analyses", "WHERE id = " + rowId),
                "拒绝后记录仍在");

        long adminAudits = DbFixture.count("audit_logs",
                "WHERE action = 'RESUME_ANALYSIS_ACCESS' AND user_id = " + adminUser);
        ra.delete(admin, rowId);
        assertEquals(0, DbFixture.count("resume_analyses", "WHERE id = " + rowId),
                "管理员删除他人记录成功");
        assertEquals(adminAudits + 1, DbFixture.count("audit_logs",
                        "WHERE action = 'RESUME_ANALYSIS_ACCESS' AND user_id = " + adminUser),
                "管理员删他人写 DELETE 审计");
        String detail = DbFixture.queryString(
                "SELECT detail FROM audit_logs WHERE action = 'RESUME_ANALYSIS_ACCESS'"
                        + " AND user_id = " + adminUser + " ORDER BY id DESC LIMIT 1");
        Map<String, Object> map = JsonUtils.readMap(detail);
        assertEquals("DELETE", map.get("action"), "detail.action=DELETE");
        assertEquals(studentBId, ((Number) map.get("studentId")).longValue(), "目标学生进 detail");

        long ownRow = ra.analyze(studentA, studentAId, j01Id, QA_RESUME).analysisId();
        long studentAudits = DbFixture.count("audit_logs", "WHERE user_id = " + studentAUser);
        ra.delete(studentA, ownRow);
        assertEquals(0, DbFixture.count("resume_analyses", "WHERE id = " + ownRow),
                "本人删除成功");
        assertEquals(studentAudits, DbFixture.count("audit_logs", "WHERE user_id = " + studentAUser),
                "本人删除零审计");
    }

    // ------------------------------------------------------------- E4 审计无 PII

    @Test
    @DisplayName("E:审计 detail 只含元数据(operator/role/studentId/action/岗位标题),无简历原文 PII")
    void auditDetailContainsNoPii() {
        ResumeAnalysisService ra = resumeAnalysisService();
        CompetitivenessService comp = competitivenessService();
        Session teacher = sessionOf(teacherUser, Role.ADVISOR, "周师");

        ra.analyze(sessionOf(adminUser, Role.ADMIN, "吴管"), studentBId, j01Id, QA_RESUME);
        comp.analyze(teacher, studentBId, j01Id, null);

        List<String> details = new ArrayList<>();
        DbFixture.manager().withConn(conn -> {
            DbFixture.guard(conn);
            try (var st = conn.createStatement();
                 var rs = st.executeQuery(
                         "SELECT detail FROM audit_logs WHERE action IN"
                                 + " ('RESUME_ANALYSIS_ACCESS','COMPETITIVENESS_ACCESS')"
                                 + " ORDER BY id DESC LIMIT 20")) {
                while (rs.next()) {
                    details.add(rs.getString(1));
                }
            }
            return null;
        });
        assertFalse(details.isEmpty(), "本测试已产生审计记录");
        List<String> allowedKeys = List.of("operator", "operatorRole", "studentId",
                "action", "jobTitle", "analysisId", "targetJobId");
        List<String> piiSamples = List.of("13812345678", "qianjia@example.com",
                "441323200001011234", "202442339901", "孙乙", "钱甲", "李丙");
        for (String detail : details) {
            Map<String, Object> map = JsonUtils.readMap(detail);
            for (String key : map.keySet()) {
                assertTrue(allowedKeys.contains(key), "审计 detail 只含元数据键,出现:" + key);
            }
            for (String pii : piiSamples) {
                assertFalse(detail.contains(pii), "审计 detail 不含 PII:" + pii);
            }
        }
    }

    // ------------------------------------------------------------- D 库内复算

    @Test
    @DisplayName("D:张三对 J01 覆盖率 8/8.5 独立 SQL 复算;池 123/rankTotal 124;热门技能前 4")
    void zhangsanJ01GoldenCoverageIndependentRecompute() {
        JobCompetitionService svc = jobCompetitionService();
        Session zhangsan = new Session(zhangsanUser, "student01", Role.STUDENT, "张三");
        JobCompetitionService.CompetitionResult result = svc.analyze(zhangsan, j01Id);

        // ---- 独立 SQL 复算张三对 J01 的必需加权覆盖(手写公式,不走 CoverageMetric)。
        double[] recompute = DbFixture.manager().withConn(conn -> {
            DbFixture.guard(conn);
            double weighted = 0.0;
            double weightSum = 0.0;
            try (var ps = conn.prepareStatement(
                    "SELECT js.min_level, js.weight,"
                            + " (SELECT ss.level FROM student_skills ss"
                            + " WHERE ss.skill_id = js.skill_id AND ss.student_id = ?)"
                            + " FROM job_skills js"
                            + " WHERE js.job_id = ? AND js.importance = 'REQUIRED'")) {
                ps.setLong(1, zhangsanId);
                ps.setLong(2, j01Id);
                try (var rs = ps.executeQuery()) {
                    while (rs.next()) {
                        int minLevel = rs.getInt(1);
                        double weight = rs.getDouble(2);
                        int level = rs.getInt(3);
                        double cov = level <= 0 ? 0.0
                                : Math.min((double) level / minLevel, 1.0);
                        weighted += cov * weight;
                        weightSum += weight;
                    }
                }
            }
            return new double[]{weighted, weightSum};
        });
        assertTrue(recompute[1] > 0, "J01 有必需技能样本");
        double expectedCoverage = recompute[0] / recompute[1];
        assertEquals(8.0, recompute[0], 1e-9, "张三对 J01 加权覆盖合计 = 8(8/8.5 黄金口径)");
        assertEquals(8.5, recompute[1], 1e-9, "J01 必需权重和 = 8.5");
        assertNotNull(result.yourCoverage(), "学生本人有覆盖率");
        assertEquals(expectedCoverage, result.yourCoverage(), 1e-9,
                "你的覆盖率 = 独立复算加权值 " + expectedCoverage);

        // ---- 池口径:3 演示(4 - 本人张三)+ 120 合成 = 123;排名分母 +1 = 124。
        assertEquals(123, result.candidateCount(), "候选人池 = 123(排除本人)");
        assertEquals(124, result.rankTotal(), "排名分母 = 池 + 本人 = 124");
        assertTrue(result.yourRank() >= 1 && result.yourRank() <= 124,
                "本人排名 ∈ [1,124](实际 " + result.yourRank() + ")");

        // ---- 热门技能前 4:权重降序(同权重技能 id 升序)独立 SQL 复算。
        List<String> expectHot = DbFixture.manager().withConn(conn -> {
            DbFixture.guard(conn);
            List<String> names = new ArrayList<>();
            try (var ps = conn.prepareStatement(
                    "SELECT k.name FROM job_skills js"
                            + " JOIN skills k ON js.skill_id = k.id"
                            + " WHERE js.job_id = ? AND js.importance = 'REQUIRED'"
                            + " ORDER BY js.weight DESC, js.skill_id ASC LIMIT 4")) {
                ps.setLong(1, j01Id);
                try (var rs = ps.executeQuery()) {
                    while (rs.next()) {
                        names.add(rs.getString(1));
                    }
                }
            }
            return names;
        });
        assertEquals(4, expectHot.size(), "J01 必需技能 ≥ 4 条");
        assertEquals(expectHot, result.hotSkills(), "热门技能 = 权重降序前 4(SQL 独立复算)");
    }

    @Test
    @DisplayName("D:老师账号纯聚合无排名(yourCoverage/Rank 为 null),结果不出现真实姓名")
    void teacherSeesAggregatesOnlyWithoutPersonalRank() {
        JobCompetitionService svc = jobCompetitionService();
        Session teacher = sessionOf(teacherUser, Role.ADVISOR, "周师");
        Session admin = sessionOf(adminUser, Role.ADMIN, "吴管");

        for (Session s : List.of(teacher, admin)) {
            JobCompetitionService.CompetitionResult result = svc.analyze(s, j01Id);
            assertNull(result.yourCoverage(), s.realName() + " 无学生档案 → 无你的覆盖率");
            assertNull(result.yourRank(), "无你的排名");
            assertEquals(124, result.candidateCount(), "无本人排除 → 池 = 4 演示 + 120 合成");
            assertEquals(124, result.rankTotal(), "非学生 rankTotal 仍为池大小");
            String dump = result.toString();
            assertFalse(dump.contains("张三"), "结果不出现候选人真实姓名");
            assertFalse(dump.contains("李四"), "结果不出现候选人真实姓名");
            assertFalse(dump.contains("王五"), "结果不出现候选人真实姓名");
            assertFalse(dump.contains("赵六"), "结果不出现候选人真实姓名");
        }
        // 学生本人则一定有排名(对照)。
        JobCompetitionService.CompetitionResult student =
                svc.analyze(new Session(zhangsanUser, "student01", Role.STUDENT, "张三"), j01Id);
        assertNotNull(student.yourCoverage(), "登录学生本人有覆盖率");
        assertNotNull(student.yourRank(), "登录学生本人有排名");
    }

    // ------------------------------------------------------------- A6 落库无 PII

    @Test
    @DisplayName("A:落库脱敏文本不含原文 PII(手机/邮箱/身份证/姓名/学号全占位)")
    void storedRedactedTextContainsNoRawPii() {
        ResumeAnalysisService ra = resumeAnalysisService();
        Session studentA = sessionOf(studentAUser, Role.STUDENT, "钱甲");
        long id = ra.analyze(studentA, studentAId, j01Id, QA_RESUME).analysisId();

        String stored = DbFixture.queryString(
                "SELECT resume_text_redacted FROM resume_analyses WHERE id = " + id);
        assertFalse(stored.contains("13812345678"), "库内无原手机号");
        assertFalse(stored.contains("zhangsan@example.com"), "库内无原邮箱");
        assertFalse(stored.contains("441323200001011234"), "库内无原身份证");
        assertFalse(stored.contains("钱甲"), "库内无档案姓名");
        assertFalse(stored.contains("202442330101"), "库内无学号");
        assertTrue(stored.contains("[PHONE]") && stored.contains("[EMAIL]")
                && stored.contains("[ID]") && stored.contains("[NAME]")
                && stored.contains("[STUDENT_NO]"), "五类占位齐全");
    }

    // ------------------------------------------------------------- F.4 幂等

    @Test
    @DisplayName("F:SchemaInitializer 幂等——连跑两遍不炸;resume_analyses 无原文列")
    void schemaInitializerIdempotentAndNoRawColumn() {
        ConnectionManager m = DbFixture.manager();
        SchemaInitializer initializer = new SchemaInitializer(m);
        assertDoesNotThrow(initializer::initialize, "第二次 initialize(夹具已建过)不炸");
        assertDoesNotThrow(initializer::initialize, "第三次 initialize 仍不炸");

        // resume_analyses 表列集合:设计 10 列,无原文列。
        List<String> columns = DbFixture.manager().withConn(conn -> {
            DbFixture.guard(conn);
            List<String> names = new ArrayList<>();
            try (var st = conn.createStatement();
                 var rs = st.executeQuery(
                         "SELECT column_name FROM information_schema.columns"
                                 + " WHERE table_schema = DATABASE()"
                                 + " AND table_name = 'resume_analyses' ORDER BY ordinal_position")) {
                while (rs.next()) {
                    names.add(rs.getString(1));
                }
            }
            return names;
        });
        assertEquals(List.of("id", "user_id", "student_id", "job_id", "resume_hash",
                        "resume_text_redacted", "score", "missing_keywords",
                        "suggestions", "created_at"), columns,
                "resume_analyses 只有设计列,无简历原文列");
    }

    @Test
    @DisplayName("F:老库补建路径:删表模拟 22 表环境,initialize 幂等补建且表可用")
    void schemaInitializerBackfillsMissingResumeAnalysesTable() {
        ConnectionManager m = DbFixture.manager();
        // 只动 skillmatch_test(守卫模式沿用);删表前的行均来自本套件测试用户。
        DbFixture.manager().withConn(conn -> {
            DbFixture.guard(conn);
            try (var st = conn.createStatement()) {
                st.executeUpdate("DROP TABLE IF EXISTS resume_analyses");
            }
            return null;
        });
        assertEquals(0, DbFixture.queryLong(
                "SELECT COUNT(*) FROM information_schema.tables"
                        + " WHERE table_schema = DATABASE() AND table_name = 'resume_analyses'"),
                "删表后模拟 22 表老库");

        // 老库补建:initialize 发现缺表 → 执行 resume_analyses.sql(IF NOT EXISTS)。
        SchemaInitializer initializer = new SchemaInitializer(m);
        initializer.initialize();
        assertEquals(1, DbFixture.queryLong(
                "SELECT COUNT(*) FROM information_schema.tables"
                        + " WHERE table_schema = DATABASE() AND table_name = 'resume_analyses'"),
                "initialize 补建了 resume_analyses");

        // 幂等:补建后再跑两遍不炸、不重复建。
        assertDoesNotThrow(initializer::initialize);
        assertDoesNotThrow(initializer::initialize);

        // 补建的表立即可用(诊断服务冒烟)。
        ResumeAnalysisService ra = resumeAnalysisService();
        long id = ra.analyze(sessionOf(studentAUser, Role.STUDENT, "钱甲"),
                studentAId, j01Id, QA_RESUME).analysisId();
        assertEquals(1, DbFixture.count("resume_analyses", "WHERE id = " + id),
                "补建表可正常插入诊断记录");
    }

    // ------------------------------------------------------------ 夹具助手

    private static Session sessionOf(long userId, Role role, String realName) {
        String username = DbFixture.queryString("SELECT username FROM users WHERE id = " + userId);
        return new Session(userId, username, role, realName);
    }

    private static ResumeAnalysisService resumeAnalysisService() {
        ConnectionManager m = DbFixture.manager();
        return new ResumeAnalysisService(
                new com.dgut.skillmatch.service.AccessService(
                        new UserDao(m), new StudentDao(m)),
                new TransactionManager(m),
                new StudentDao(m), new MajorDao(m), new StudentSkillDao(m),
                new ProjectDao(m), new ExperienceDao(m), new CertificateDao(m),
                new CareerPreferenceDao(m), new JobDao(m), new JobSkillDao(m),
                new JobMajorDao(m), new JobCategoryDao(m), new SkillDao(m),
                new ResumeAnalysisDao(m), new AuditLogDao(m));
    }

    private static CompetitivenessService competitivenessService() {
        ConnectionManager m = DbFixture.manager();
        return new CompetitivenessService(
                new com.dgut.skillmatch.service.AccessService(
                        new UserDao(m), new StudentDao(m)),
                new TransactionManager(m),
                new StudentDao(m), new MajorDao(m), new StudentSkillDao(m),
                new ProjectDao(m), new ExperienceDao(m), new CertificateDao(m),
                new CareerPreferenceDao(m), new JobDao(m), new JobSkillDao(m),
                new JobMajorDao(m), new JobCategoryDao(m), new AuditLogDao(m));
    }

    private static JobCompetitionService jobCompetitionService() {
        ConnectionManager m = DbFixture.manager();
        return new JobCompetitionService(
                new com.dgut.skillmatch.service.AccessService(
                        new UserDao(m), new StudentDao(m)),
                new JobDao(m), new JobSkillDao(m), new StudentDao(m),
                new MajorDao(m), new StudentSkillDao(m), new JobCategoryDao(m));
    }
}