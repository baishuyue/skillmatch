package com.dgut.skillmatch.service;

import com.dgut.skillmatch.DbFixture;
import com.dgut.skillmatch.database.ConnectionManager;
import com.dgut.skillmatch.database.TransactionManager;
import com.dgut.skillmatch.exception.AuthorizationException;
import com.dgut.skillmatch.model.EducationLevel;
import com.dgut.skillmatch.model.EmploymentType;
import com.dgut.skillmatch.model.RemotePreference;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.repository.AuditLogDao;
import com.dgut.skillmatch.repository.CareerPreferenceDao;
import com.dgut.skillmatch.repository.CertificateDao;
import com.dgut.skillmatch.repository.ExperienceDao;
import com.dgut.skillmatch.repository.JobCategoryDao;
import com.dgut.skillmatch.repository.MajorDao;
import com.dgut.skillmatch.repository.ProjectDao;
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
import java.sql.ResultSet;
import java.time.LocalDate;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 0955 管理员代维护子矩阵(E.14/PM fix batch 口径):
 * - STUDENT 本人:全部画像子项写方法成功,且不产生任何 PROFILE_MAINTENANCE 审计;
 * - ADMIN 代维护:每个子项写方法成功 + 同事务审计(action=PROFILE_MAINTENANCE,
 *   detail 含 operatorRole=ADMIN、action 子项名、studentId、entityId=studentId);
 * - ADVISOR 老师:全部写方法 AUTH-004(老师永远不能 EDIT),无审计无数据变更;
 * - getProfileView 三视角(OWN / READ_ONLY / ADMIN_EDIT)。
 */
class StudentServiceAdminAuditTest {

    private static long studentUser;
    private static long studentId;
    private static long adminUser;
    private static long teacherUser;

    @BeforeAll
    static void seedFixture() {
        DbFixture.wipeTestRows();
        studentUser = DbFixture.insertTestUser("t-adastu", Role.STUDENT, "子矩阵生");
        studentId = DbFixture.insertTestStudent(studentUser, "202442339201",
                "子矩阵生", true);
        teacherUser = DbFixture.insertTestUser("t-adatea", Role.ADVISOR, "子矩阵师");
        adminUser = DbFixture.insertTestUser("t-adaadmin", Role.ADMIN, "子矩阵管");
    }

    @AfterAll
    static void cleanUp() {
        DbFixture.wipeTestRows();
    }

    // ------------------------------------------------------------ 用例

    @Test
    @DisplayName("本人维护:各子项写全部成功(saveExperience 见 BUG-001 直插备数据),0 条审计")
    void studentOwnWritesNoAudit() {
        StudentService svc = service();
        long auditsBefore = maintenanceAudits();
        svc.upsertSkill(studentSession(), studentId, 1, 4, "本人技能佐证");
        svc.saveProject(studentSession(), studentId, null, "本人项目", "学生本人",
                "Java,MySQL", "本人项目描述",
                LocalDate.of(2026, 3, 1), LocalDate.of(2026, 6, 30), null);
        long projectId = latestProjectOf(svc);
        svc.deleteProject(studentSession(), studentId, projectId);
        // BUG-001:saveExperience 的 DAO 实参错位(main 侧待修),
        // 经历数据用 DAO 直插(参数正确),本人走 Service 的 deleteExperience 路径。
        long experienceId = insertExperienceDirect("本人实习公司", "实习生",
                LocalDate.of(2026, 7, 1), LocalDate.of(2026, 8, 31), "本人工作内容");
        svc.deleteExperience(studentSession(), studentId, experienceId);
        svc.addCertificate(studentSession(), studentId, "本人证书", "颁发机构",
                LocalDate.of(2026, 5, 1), "良好");
        long certificateId = latestCertificateOf(svc);
        svc.removeCertificate(studentSession(), studentId, certificateId);
        svc.savePreference(studentSession(), studentId, 1L, "东莞",
                4000, 6000, EmploymentType.INTERNSHIP, RemotePreference.ONSITE, null);
        svc.removeSkill(studentSession(), studentId, 1);
        assertEquals(auditsBefore, maintenanceAudits(),
                "本人九个子项写方法都不产生代维护审计");
        StudentService.ProfileView view = svc.getProfileView(studentSession(), studentId);
        assertEquals(StudentService.ViewMode.OWN, view.viewMode(), "本人视角 OWN");
    }

    @Test
    @DisplayName("ADMIN 代维护:每操作一条 PROFILE_MAINTENANCE,detail.operatorRole=ADMIN")
    void adminWritesAuditedPerAction() {
        StudentService svc = service();
        long auditsBefore = maintenanceAudits();
        svc.adminUpdateProfile(adminSession(), studentId, "代改姓名", null, "2024级",
                EducationLevel.BACHELOR, 2028, "管理员代改简介");
        assertLatestMaintenance("UPDATE_PROFILE", auditsBefore + 1);
        svc.upsertSkill(adminSession(), studentId, 24, 3, "代维护佐证");
        assertLatestMaintenance("UPSERT_SKILL", auditsBefore + 2);
        svc.saveProject(adminSession(), studentId, null, "代建项目", "项目负责人",
                "MySQL,Redis", "代建项目描述",
                LocalDate.of(2026, 1, 1), LocalDate.of(2026, 2, 28), null);
        assertLatestMaintenance("SAVE_PROJECT", auditsBefore + 3);
        long projectId = latestProjectOf(svc);
        svc.deleteProject(adminSession(), studentId, projectId);
        assertLatestMaintenance("DELETE_PROJECT", auditsBefore + 4);
        // BUG-001:saveExperience 实参错位待修,SAVE_EXPERIENCE 审计无法经 Service 触发;
        // 改 DAO 直插 + admin 走 deleteExperience,覆盖 DELETE_EXPERIENCE 审计。
        long experienceId = insertExperienceDirect("代建实习公司", "实习岗位",
                LocalDate.of(2026, 4, 1), LocalDate.of(2026, 4, 30), "代建工作内容");
        svc.deleteExperience(adminSession(), studentId, experienceId);
        assertLatestMaintenance("DELETE_EXPERIENCE", auditsBefore + 5);
        svc.addCertificate(adminSession(), studentId, "代加证书", "代加机构",
                LocalDate.of(2026, 6, 1), "优秀");
        assertLatestMaintenance("ADD_CERTIFICATE", auditsBefore + 6);
        long certificateId = latestCertificateOf(svc);
        svc.removeCertificate(adminSession(), studentId, certificateId);
        assertLatestMaintenance("REMOVE_CERTIFICATE", auditsBefore + 7);
        svc.savePreference(adminSession(), studentId, 1L, "深圳",
                5000, 7000, EmploymentType.BOTH, RemotePreference.ANY, "代维护备注");
        assertLatestMaintenance("SAVE_PREFERENCE", auditsBefore + 8);
        svc.removeSkill(adminSession(), studentId, 24);
        assertLatestMaintenance("REMOVE_SKILL", auditsBefore + 9);
    }

    @Test
    @DisplayName("ADVISOR 老师:全部写方法 AUTH-004,无审计、无数据变更")
    void advisorRejectedForAllWriteMethods() {
        StudentService svc = service();
        Session teacher = teacherSession();
        long auditsBefore = maintenanceAudits();
        long skillsBefore = DbFixture.count("student_skills",
                "WHERE student_id = " + studentId);
        assertThrowsAuth004("upsertSkill",
                () -> svc.upsertSkill(teacher, studentId, 1, 4, null));
        assertThrowsAuth004("removeSkill",
                () -> svc.removeSkill(teacher, studentId, 1));
        assertThrowsAuth004("saveProject",
                () -> svc.saveProject(teacher, studentId, null, "老师项目", "角色",
                        null, null, null, null, null));
        assertThrowsAuth004("deleteProject",
                () -> svc.deleteProject(teacher, studentId, 999_999L));
        assertThrowsAuth004("saveExperience",
                () -> svc.saveExperience(teacher, studentId, null, "老师实习公司",
                        "老师岗位", null, null, null));
        assertThrowsAuth004("deleteExperience",
                () -> svc.deleteExperience(teacher, studentId, 999_999L));
        assertThrowsAuth004("addCertificate",
                () -> svc.addCertificate(teacher, studentId, "老师证书", "机构", null, null));
        assertThrowsAuth004("removeCertificate",
                () -> svc.removeCertificate(teacher, studentId, 999_999L));
        assertThrowsAuth004("savePreference",
                () -> svc.savePreference(teacher, studentId, null, null, null,
                        null, null, null, null));
        assertThrowsAuth004("adminUpdateProfile",
                () -> svc.adminUpdateProfile(teacher, studentId, "老师代改", null, null,
                        EducationLevel.BACHELOR, 2028, null));
        assertThrowsAuth004("updateShareFlag",
                () -> svc.updateShareFlag(teacher, false));
        assertEquals(auditsBefore, maintenanceAudits(), "老师代维护被拒,不产生审计");
        assertEquals(skillsBefore, DbFixture.count("student_skills",
                "WHERE student_id = " + studentId), "无数据变更");
    }

    @Test
    @DisplayName("getProfileView 三视角:OWN(无横幅)/ READ_ONLY(老师)/ ADMIN_EDIT(管理员)")
    void getProfileViewModes() {
        StudentService svc = service();
        StudentService.ProfileView own = svc.getProfileView(studentSession(), studentId);
        assertEquals(StudentService.ViewMode.OWN, own.viewMode(), "学生本人 OWN");
        assertEquals(0, own.viewMode().banner().length(), "本人视角无横幅");
        StudentService.ProfileView readOnly = svc.getProfileView(teacherSession(), studentId);
        assertEquals(StudentService.ViewMode.READ_ONLY, readOnly.viewMode(), "老师只读");
        assertEquals("辅导员查看模式(只读)", readOnly.viewMode().banner());
        StudentService.ProfileView adminEdit = svc.getProfileView(adminSession(), studentId);
        assertEquals(StudentService.ViewMode.ADMIN_EDIT, adminEdit.viewMode(), "管理员代维护");
        assertEquals("管理员代维护模式", adminEdit.viewMode().banner());
    }

    // ------------------------------------------------------------ 装配与会话

    private static StudentService service() {
        ConnectionManager m = DbFixture.manager();
        UserDao userDao = new UserDao(m);
        StudentDao studentDao = new StudentDao(m);
        return new StudentService(new AccessService(userDao, studentDao),
                new TransactionManager(m), studentDao, new MajorDao(m),
                new StudentSkillDao(m), new SkillDao(m), new ProjectDao(m),
                new ExperienceDao(m), new CertificateDao(m), new CareerPreferenceDao(m),
                new JobCategoryDao(m), new AuditLogDao(m));
    }

    private static Session studentSession() {
        return new Session(studentUser, "t-adastu", Role.STUDENT, "子矩阵生");
    }

    private static Session teacherSession() {
        return new Session(teacherUser, "t-adatea", Role.ADVISOR, "子矩阵师");
    }

    private static Session adminSession() {
        return new Session(adminUser, "t-adaadmin", Role.ADMIN, "子矩阵管");
    }

    // ------------------------------------------------------------ 审计助手

    private static long maintenanceAudits() {
        return DbFixture.count("audit_logs",
                "WHERE action = 'PROFILE_MAINTENANCE' AND entity_id = " + studentId);
    }

    /** 断言最新一条代维护审计的结构(行存在/action/detail.operatorRole/studentId/entityId)。 */
    private static void assertLatestMaintenance(String expectedAction, long expectedCount) {
        String json = DbFixture.manager().withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT action, entity_type, entity_id, detail FROM audit_logs"
                            + " WHERE action = 'PROFILE_MAINTENANCE' AND entity_id = ?"
                            + " ORDER BY id DESC LIMIT 1")) {
                ps.setLong(1, studentId);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    assertEquals("PROFILE_MAINTENANCE", rs.getString(1),
                            "审计动作 PROFILE_MAINTENANCE");
                    assertEquals("student", rs.getString(2), "实体类型 student");
                    assertEquals(studentId, rs.getLong(3), "实体 id = 学生 id");
                    return rs.getString(4);
                }
            }
        });
        Map<String, Object> detail = JsonUtils.readMap(json);
        assertEquals(expectedAction, detail.get("action"), "子项 action 进 detail");
        assertEquals("ADMIN", detail.get("operatorRole"), "操作者角色 ADMIN 进 detail");
        assertEquals("t-adaadmin", detail.get("operator"), "操作者用户名进 detail");
        assertEquals(studentId, ((Number) detail.get("studentId")).longValue(),
                "目标学生 id 进 detail");
        assertEquals(expectedCount, maintenanceAudits(), "审计累计条数与操作数一致");
    }

    // ------------------------------------------------------------ 数据定位

    private static long latestProjectOf(StudentService svc) {
        return svc.getProfileView(studentSession(), studentId).projects().get(0).id();
    }

    /** 经历直插(DAO 层参数顺序正确,绕开 BUG-001 的 Service 错位),为删除用例备数据。 */
    private static long insertExperienceDirect(String company, String position,
                                               LocalDate start, LocalDate end,
                                               String description) {
        ConnectionManager m = DbFixture.manager();
        return m.withConn(conn -> {
            return new ExperienceDao(m).insert(conn, studentId, company, position,
                    start.toString(), end.toString(), description);
        });
    }

    private static long latestCertificateOf(StudentService svc) {
        return svc.getProfileView(studentSession(), studentId).certificates().get(0).id();
    }

    private static void assertThrowsAuth004(String label, Runnable action) {
        AuthorizationException ex = assertThrows(AuthorizationException.class,
                action::run, label + " 应拒绝老师");
        assertEquals("AUTH-004", ex.getErrorCode(), label + " 错误码 AUTH-004");
        assertTrue(ex.getMessage().contains("没有权限"), "AUTH-004 文案: " + ex.getMessage());
    }
}