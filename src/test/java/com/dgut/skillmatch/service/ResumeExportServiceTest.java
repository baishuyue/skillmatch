package com.dgut.skillmatch.service;

import com.dgut.skillmatch.DbFixture;
import com.dgut.skillmatch.database.ConnectionManager;
import com.dgut.skillmatch.exception.AuthorizationException;
import com.dgut.skillmatch.exception.ValidationException;
import com.dgut.skillmatch.model.CareerPreference;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.repository.CareerPreferenceDao;
import com.dgut.skillmatch.repository.CertificateDao;
import com.dgut.skillmatch.repository.ExperienceDao;
import com.dgut.skillmatch.repository.ProjectDao;
import com.dgut.skillmatch.repository.StudentDao;
import com.dgut.skillmatch.service.ResumeExportService.ResumeData;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.xml.sax.InputSource;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.StringReader;
import java.math.BigDecimal;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * F-03 简历导出:服务层取数与 Markdown/HTML 渲染。
 *
 * <p>覆盖:Markdown 结构与画像一致(含岗位要求技能排前)、
 * HTML 良构可解析且动态文本转义、空画像只剩骨架、
 * 目标岗位缺失/未发布 ValidationException、非学生 AUTH-004、
 * 无目标岗位时求职意向回落偏好类别。
 *
 * <p>隐私口径:导出不包含学号;手机/邮箱本就不在画像数据模型里。
 * 文件写入失败→UI 提示属界面行为(两步走 save),不做无头自动化。
 */
@DisplayName("F-03 简历导出:画像 → Markdown/HTML,权限与隐私口径")
class ResumeExportServiceTest {
    private static Session stuSession;
    private static Session stu2Session;
    private static Session teaSession;
    private static long stuRowId;
    private static long jobId;
    private static long archivedJobId;

    @BeforeAll
    static void seedFixture() {
        DbFixture.wipeTestRows();
        long stuUser = DbFixture.insertTestUser("t-f03stu", Role.STUDENT, "导出生");
        stuRowId = DbFixture.insertTestStudent(stuUser, "t-f03-no-001", "t-f03-导出生", true);
        stuSession = new Session(stuUser, "t-f03stu", Role.STUDENT, "导出生");
        // 技能:1=Java(岗位 REQUIRED)、24=MySQL(岗位 PREFERRED)、18=HTML(未要求)。
        DbFixture.insertTestStudentSkill(stuRowId, 1, 4);
        DbFixture.insertTestStudentSkill(stuRowId, 24, 3);
        DbFixture.insertTestStudentSkill(stuRowId, 18, 5);
        insertProject(stuRowId);
        insertExperience(stuRowId);
        insertCertificate(stuRowId);
        insertBio(stuRowId);
        insertPreference(stuRowId, 1L);
        long stu2User = DbFixture.insertTestUser("t-f03stu2", Role.STUDENT, "空档案生");
        DbFixture.insertTestStudent(stu2User, "t-f03-no-002", "t-f03-空档案生", true);
        stu2Session = new Session(stu2User, "t-f03stu2", Role.STUDENT, "空档案生");
        long teaUser = DbFixture.insertTestUser("t-f03tea", Role.ADVISOR, "导出师");
        teaSession = new Session(teaUser, "t-f03tea", Role.ADVISOR, "导出师");
        jobId = insertJob("t-f03-目标岗位", "PUBLISHED", LocalDateTime.now().minusDays(1));
        archivedJobId = insertJob("t-f03-下架岗位", "ARCHIVED", LocalDateTime.now().minusDays(2));
        insertJobSkill(jobId, 1, "REQUIRED", 3, new BigDecimal("3.0"));
        insertJobSkill(jobId, 24, "PREFERRED", 3, new BigDecimal("2.0"));
    }

    @AfterAll
    static void cleanFixture() {
        DbFixture.manager().withConn(conn -> {
            DbFixture.guard(conn);
            try (Statement st = conn.createStatement()) {
                // job_skills 随 jobs FK CASCADE;岗位行按标题前缀清。
                st.execute("DELETE FROM jobs WHERE title LIKE 't-f03-%'");
            }
            return null;
        });
        DbFixture.wipeTestRows();
    }

    @Test
    @DisplayName("Markdown 结构与画像一致(标题/意向/各分节;岗位要求技能排前;不含学号)")
    void markdownStructureMatchesProfile() {
        ResumeExportService svc = service();
        ResumeData data = svc.load(stuSession, jobId);
        String md = svc.toMarkdown(data);
        assertTrue(md.startsWith("# t-f03-导出生"), md);
        assertTrue(md.contains("求职意向:t-f03-目标岗位"), md);
        assertTrue(md.contains("## 基本信息"), md);
        assertTrue(md.contains("年级:2024级"), md);
        assertTrue(md.contains("学历:本科"), md);
        assertTrue(md.contains("个人简介:学习委员,负责 <班级主页> 维护"), md);
        assertTrue(md.contains("## 技能"), md);
        int java = md.indexOf("Java(4 级)");
        int mysql = md.indexOf("MySQL(3 级)");
        int html = md.indexOf("HTML(5 级)");
        assertTrue(java >= 0, "Java 应入简历");
        assertTrue(mysql > java, "岗位 REQUIRED 技能应排在 PREFERRED 前");
        assertTrue(html > mysql, "岗位未要求的技能排在要求的后面(不按等级抢位)");
        assertTrue(md.contains("## 项目"), md);
        assertTrue(md.contains("### t-f03-二手平台(后端开发)"), md);
        assertTrue(md.contains("2024-03 ~ 2024-06"), md);
        assertTrue(md.contains("- 技术栈:Java、Spring Boot"), md);
        assertTrue(md.contains("- 实现 12 个 RESTful 接口"), md);
        assertTrue(md.contains("## 实习"), md);
        assertTrue(md.contains("### t-f03-星图 · Java 后端开发实习生"), md);
        assertTrue(md.contains("2024-07 至今"), md);
        assertTrue(md.contains("- 参与订单模块接口开发与缺陷修复"), md);
        assertTrue(md.contains("## 证书"), md);
        assertTrue(md.contains("- t-f03-软考程序员(60 · 2024-09)"), md);
        assertFalse(md.contains("t-f03-no-001"), "学号不进简历");
    }

    @Test
    @DisplayName("HTML 良构可解析,动态文本 XHTML 转义(浏览器可打开/打印)")
    void htmlIsWellFormedAndEscaped() throws Exception {
        ResumeExportService svc = service();
        ResumeData data = svc.load(stuSession, jobId);
        String html = svc.toHtml(data);
        assertDoesNotThrow(() -> DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(new InputSource(new StringReader(html))));
        org.w3c.dom.Document doc = DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(new InputSource(new StringReader(html)));
        assertEquals("html", doc.getDocumentElement().getNodeName());
        assertEquals("t-f03-导出生 - 简历",
                doc.getElementsByTagName("title").item(0).getTextContent());
        assertTrue(html.contains("求职意向:t-f03-目标岗位"), html);
        assertTrue(html.contains("<li>Java(4 级)</li>"), html);
        assertTrue(html.contains("&lt;班级主页&gt;"), "简介里的 < > 必须转义");
        assertFalse(html.contains("<班级主页>"), "不允许出现未转义的动态尖括号");
    }

    @Test
    @DisplayName("空画像只剩骨架:标题 + 未填写意向,无技能/项目/实习/证书分节")
    void emptyProfileYieldsSkeletonResume() {
        ResumeExportService svc = service();
        ResumeData data = svc.load(stu2Session, null);
        String md = svc.toMarkdown(data);
        assertTrue(md.startsWith("# t-f03-空档案生"), md);
        assertTrue(md.contains("求职意向:未填写(可在「求职偏好」补充)"), md);
        assertFalse(md.contains("## 技能"), md);
        assertFalse(md.contains("## 项目"), md);
        assertFalse(md.contains("## 实习"), md);
        assertFalse(md.contains("## 证书"), md);
        assertDoesNotThrow(() -> DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(new InputSource(new StringReader(svc.toHtml(data)))));
    }

    @Test
    @DisplayName("目标岗位缺失或未发布 → ValidationException")
    void targetJobMustExistAndBePublished() {
        ResumeExportService svc = service();
        ValidationException missing = assertThrows(ValidationException.class,
                () -> svc.load(stuSession, 9_999_999L));
        assertEquals("目标岗位不存在", missing.getMessage());
        ValidationException archived = assertThrows(ValidationException.class,
                () -> svc.load(stuSession, archivedJobId));
        assertEquals("目标岗位不存在或未发布", archived.getMessage());
    }

    @Test
    @DisplayName("非学生角色不可导出(AUTH-004):简历仅学生本人")
    void nonStudentCannotExport() {
        ResumeExportService svc = service();
        AuthorizationException denied = assertThrows(AuthorizationException.class,
                () -> svc.load(teaSession, null));
        assertEquals("AUTH-004", denied.getErrorCode());
    }

    @Test
    @DisplayName("无目标岗位时求职意向回落偏好类别名")
    void intentFallsBackToPreferenceCategory() {
        ResumeData data = service().load(stuSession, null);
        assertEquals("后端开发", data.intentText(), "种子类别 1 = 后端开发");
    }

    // ------------------------------------------------------------ 夹具与工厂

    private static ResumeExportService service() {
        ConnectionManager manager = DbFixture.manager();
        com.dgut.skillmatch.repository.UserDao userDao =
                new com.dgut.skillmatch.repository.UserDao(manager);
        return new ResumeExportService(
                new com.dgut.skillmatch.service.AccessService(userDao, new StudentDao(manager)),
                new StudentDao(manager), new com.dgut.skillmatch.repository.MajorDao(manager),
                new com.dgut.skillmatch.repository.StudentSkillDao(manager),
                new ProjectDao(manager), new ExperienceDao(manager),
                new CertificateDao(manager), new CareerPreferenceDao(manager),
                new com.dgut.skillmatch.repository.JobDao(manager),
                new com.dgut.skillmatch.repository.JobCategoryDao(manager),
                new com.dgut.skillmatch.repository.JobSkillDao(manager));
    }

    private static void insertProject(long studentId) {
        DbFixture.manager().withConn(conn -> {
            DbFixture.guard(conn);
            new ProjectDao(DbFixture.manager()).insert(conn, studentId, "t-f03-二手平台",
                    "后端开发", "Java、Spring Boot",
                    "实现 12 个 RESTful 接口\n用 Redis 缓存热点数据",
                    "2024-03-01", "2024-06-30", null);
            return null;
        });
    }

    private static void insertExperience(long studentId) {
        DbFixture.manager().withConn(conn -> {
            DbFixture.guard(conn);
            new ExperienceDao(DbFixture.manager()).insert(conn, studentId, "t-f03-星图",
                    "Java 后端开发实习生", "2024-07-01", null,
                    "参与订单模块接口开发与缺陷修复");
            return null;
        });
    }

    private static void insertCertificate(long studentId) {
        DbFixture.manager().withConn(conn -> {
            DbFixture.guard(conn);
            new CertificateDao(DbFixture.manager()).insert(conn, studentId,
                    "t-f03-软考程序员", null, "2024-09-15", "60");
            return null;
        });
    }

    private static void insertBio(long studentId) {
        DbFixture.manager().withConn(conn -> {
            DbFixture.guard(conn);
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE students SET bio = ? WHERE id = ?")) {
                ps.setString(1, "学习委员,负责 <班级主页> 维护");
                ps.setLong(2, studentId);
                ps.executeUpdate();
            }
            return null;
        });
    }

    private static void insertPreference(long studentId, long categoryId) {
        DbFixture.manager().withConn(conn -> {
            DbFixture.guard(conn);
            new CareerPreferenceDao(DbFixture.manager()).upsert(conn,
                    new CareerPreference(studentId, categoryId, null, null, null, null,
                            null, null));
            return null;
        });
    }

    private static long insertJob(String title, String status, LocalDateTime publishedAt) {
        return DbFixture.manager().withConn(conn -> {
            DbFixture.guard(conn);
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO jobs (title, category_id, company_name, city,"
                            + " salary_min, salary_max, education_requirement,"
                            + " description, employment_type, work_mode, status,"
                            + " published_at) VALUES (?, 1, 't-f03-用人单位', '导出城',"
                            + " 8000, 12000, 'BACHELOR', 'F-03 导出用测试岗位描述',"
                            + " 'BOTH', 'ONSITE', ?, ?)",
                    Statement.RETURN_GENERATED_KEYS)) {
                ps.setString(1, title);
                ps.setString(2, status);
                ps.setTimestamp(3,
                        publishedAt == null ? null : Timestamp.valueOf(publishedAt));
                ps.executeUpdate();
                try (ResultSet rs = ps.getGeneratedKeys()) {
                    rs.next();
                    return rs.getLong(1);
                }
            }
        });
    }

    private static void insertJobSkill(long jobId, long skillId, String importance,
                                       int minLevel, BigDecimal weight) {
        DbFixture.manager().withConn(conn -> {
            DbFixture.guard(conn);
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO job_skills (job_id, skill_id, importance, min_level, weight)"
                            + " VALUES (?, ?, ?, ?, ?)")) {
                ps.setLong(1, jobId);
                ps.setLong(2, skillId);
                ps.setString(3, importance);
                ps.setInt(4, minLevel);
                ps.setBigDecimal(5, weight);
                ps.executeUpdate();
            }
            return null;
        });
    }
}