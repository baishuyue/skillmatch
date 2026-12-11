package com.dgut.skillmatch.service;

import com.dgut.skillmatch.DbFixture;
import com.dgut.skillmatch.database.ConnectionManager;
import com.dgut.skillmatch.database.TransactionManager;
import com.dgut.skillmatch.exception.AuthorizationException;
import com.dgut.skillmatch.exception.DataAccessException;
import com.dgut.skillmatch.exception.ValidationException;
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
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.MethodOrderer;

import java.time.LocalDate;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PM fix batch fbd54f9 三处主码修复的回归测试(P4 依 T3 补齐,
 * 此前修复路径无测试覆盖):
 * - BUG-001 StudentService.saveExperience 实参错位(修复前 description 进 start 槽、
 *   startText 进 end 槽、endText 进 description 槽,DATE 列收任意文本必 SQL 失败):
 *   回归口径 = 学生本人与管理员两条维护路径的 insert/update 全部成功,
 *   且库内 company/position/start_date/end_date/description 回读逐字段一致;
 * - StudentDao.map wasNull 列错读(修复前 graduation_year 为 NULL 误映射 0):
 *   回归口径 = NULL 时学生档案读回 null,非 NULL 时读回真实年份;
 * - BUG-002 generateFromLatest 事务内回读读不到未提交行 → 由
 *   LearningPathGenerationTest 覆盖(同批次新增);
 * - ST-11 事务完整性:管理员代维护路径(画像子项写 + PROFILE_MAINTENANCE 审计)
 *   事务中段失败 → 数据与审计同事务全回滚(同生共死)。
 *
 * <p>夹具全部 t- 前缀;@BeforeAll/@AfterAll 均走 DbFixture.wipeTestRows()。
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ServiceFixRegressionTest {

    private static long studentUser;
    private static long studentId;
    private static long otherUser;
    private static long otherStudentId;
    private static long teacherUser;
    private static long adminUser;

    @BeforeAll
    static void seedFixture() {
        DbFixture.wipeTestRows();
        studentUser = DbFixture.insertTestUser("t-fixstu", Role.STUDENT, "回归生");
        studentId = DbFixture.insertTestStudent(studentUser, "20247001", "回归生", true);
        otherUser = DbFixture.insertTestUser("t-fixoth", Role.STUDENT, "同窗乙");
        otherStudentId = DbFixture.insertTestStudent(otherUser, "20247002", "同窗乙", true);
        teacherUser = DbFixture.insertTestUser("t-fixtea", Role.ADVISOR, "回归师");
        adminUser = DbFixture.insertTestUser("t-fixadm", Role.ADMIN, "回归管");
    }

    @AfterAll
    static void cleanUp() {
        DbFixture.wipeTestRows();
    }

    // ------------------------------------------------------------ BUG-001 回归

    @Test
    @Order(1)
    @DisplayName("BUG-001 回归:学生本人 saveExperience 新增成功,五字段回读逐项一致")
    void saveExperienceInsertOwnStudentRoundTrip() {
        StudentService svc = service();
        long auditsBefore = maintenanceAudits();
        svc.saveExperience(studentSession(), studentId, null,
                "回归实习公司", "后端实习生",
                LocalDate.of(2026, 7, 1), LocalDate.of(2026, 8, 31), "负责接口开发与修障");
        Map<String, Object> row = DbFixture.manager().withConn(conn -> {
            DbFixture.guard(conn);
            try (var ps = conn.prepareStatement(
                    "SELECT company, position, start_date, end_date, description"
                            + " FROM student_experiences WHERE student_id = ?"
                            + " ORDER BY id DESC LIMIT 1")) {
                ps.setLong(1, studentId);
                try (var rs = ps.executeQuery()) {
                    rs.next();
                    return Map.of("company", rs.getString(1),
                            "position", rs.getString(2),
                            "start", rs.getString(3),
                            "end", rs.getString(4),
                            "description", rs.getString(5));
                }
            }
        });
        assertEquals("回归实习公司", row.get("company"), "公司名落库一致(实参对位)");
        assertEquals("后端实习生", row.get("position"), "岗位名落库一致");
        assertEquals("2026-07-01", row.get("start"), "开始日期落库一致(BUG-001:修复前 DATE 列收描述文本)");
        assertEquals("2026-08-31", row.get("end"), "结束日期落库一致(BUG-001:修复前 DATE 列收开始日期)");
        assertEquals("负责接口开发与修障", row.get("description"),
                "描述落库一致(BUG-001:修复前描述列收结束日期)");
        assertEquals(1, DbFixture.count("student_experiences",
                "WHERE student_id = " + studentId), "经历应恰一行");
        assertEquals(auditsBefore, maintenanceAudits(), "本人维护不产生代维护审计");
    }

    @Test
    @Order(2)
    @DisplayName("BUG-001 回归:学生本人 saveExperience 更新成功,五字段更新后回读一致")
    void saveExperienceUpdateOwnStudentRoundTrip() {
        StudentService svc = service();
        long experienceId = latestExperienceId();
        svc.saveExperience(studentSession(), studentId, experienceId,
                "更新后公司", "测试开发实习生",
                LocalDate.of(2026, 9, 1), LocalDate.of(2026, 10, 31), "更新后的工作内容");
        Map<String, Object> row = DbFixture.manager().withConn(conn -> {
            DbFixture.guard(conn);
            try (var ps = conn.prepareStatement(
                    "SELECT company, position, start_date, end_date, description"
                            + " FROM student_experiences WHERE id = ?")) {
                ps.setLong(1, experienceId);
                try (var rs = ps.executeQuery()) {
                    rs.next();
                    return Map.of("company", rs.getString(1),
                            "position", rs.getString(2),
                            "start", rs.getString(3),
                            "end", rs.getString(4),
                            "description", rs.getString(5));
                }
            }
        });
        assertEquals("更新后公司", row.get("company"), "更新后公司名一致");
        assertEquals("测试开发实习生", row.get("position"), "更新后岗位名一致");
        assertEquals("2026-09-01", row.get("start"), "更新后开始日期一致");
        assertEquals("2026-10-31", row.get("end"), "更新后结束日期一致");
        assertEquals("更新后的工作内容", row.get("description"), "更新后描述一致");
        assertEquals(1, DbFixture.count("student_experiences",
                "WHERE student_id = " + studentId), "更新不新增行");
    }

    @Test
    @Order(3)
    @DisplayName("BUG-001 回归:管理员代维护 saveExperience 新增/更新均写 PROFILE_MAINTENANCE 审计")
    void adminSaveExperienceAuditedBothInsertAndUpdate() {
        StudentService svc = service();
        long auditsBefore = maintenanceAudits();
        svc.saveExperience(adminSession(), studentId, null,
                "代维护公司", "运维实习生",
                LocalDate.of(2026, 1, 5), LocalDate.of(2026, 2, 28), "代维护写入的工作内容");
        assertLatestSaveExperienceAudit(auditsBefore + 1);
        long adminInserted = latestExperienceId();
        svc.saveExperience(adminSession(), studentId, adminInserted,
                "代维护公司改", "平台运维",
                LocalDate.of(2026, 3, 1), LocalDate.of(2026, 3, 31), "代维护更新的工作内容");
        assertLatestSaveExperienceAudit(auditsBefore + 2);
        assertEquals(2, DbFixture.count("student_experiences",
                "WHERE student_id = " + studentId), "代维护两条经历(1 新增 + 1 更新)");
    }

    @Test
    @Order(4)
    @DisplayName("saveExperience 防线:老师 AUTH-004;跨学生 id VAL;空公司/日期倒序 VAL")
    void saveExperienceGuards() {
        StudentService svc = service();
        AuthorizationException teacher = assertThrows(AuthorizationException.class,
                () -> svc.saveExperience(teacherSession(), studentId, null,
                        "老师代写", "岗位", null, null, null),
                "老师代维护经历应拒绝");
        assertEquals("AUTH-004", teacher.getErrorCode(), "老师写经历 AUTH-004");
        ValidationException other = assertThrows(ValidationException.class,
                () -> svc.saveExperience(otherSession(), otherStudentId, latestExperienceId(),
                        "同窗乙偷改", "岗位", LocalDate.of(2026, 1, 1),
                        LocalDate.of(2026, 1, 31), "越权内容"),
                "其他学生传本人 id + 他人经历 id 应拒绝(requireOwnExperience)");
        assertTrue(other.getMessage().contains("实习经历不存在"),
                "越权文案: " + other.getMessage());
        ValidationException blank = assertThrows(ValidationException.class,
                () -> svc.saveExperience(studentSession(), studentId, null,
                        " ", "岗位", null, null, null),
                        "1 字公司应拒绝");
        assertTrue(blank.getMessage().contains("用人单位名称须为 2-50"),
                "单位文案: " + blank.getMessage());
        ValidationException inverted = assertThrows(ValidationException.class,
                () -> svc.saveExperience(studentSession(), studentId, null,
                        "日期倒序公司", "岗位", LocalDate.of(2026, 6, 1),
                        LocalDate.of(2026, 5, 1), "描述"),
                        "结束早于开始应拒绝");
        assertTrue(inverted.getMessage().contains("开始时间不能晚于结束时间"),
                "日期文案: " + inverted.getMessage());
    }

    // ------------------------------------------------------------ wasNull 回归

    @Test
    @Order(5)
    @DisplayName("wasNull 回归:graduation_year 为 NULL 时学生档案读回 null(修复前误读 0)")
    void graduationYearNullReadsBackNull() {
        StudentService svc = service();
        DbFixture.manager().withConn(conn -> {
            DbFixture.guard(conn);
            try (var ps = conn.prepareStatement(
                    "UPDATE students SET graduation_year = NULL WHERE id = ?")) {
                ps.setLong(1, otherStudentId);
                ps.executeUpdate();
            }
            return null;
        });
        StudentService.ProfileView view = svc.getProfileView(otherSession(), otherStudentId);
        assertEquals("同窗乙", view.student().name(), "档案读回本人");
        assertNull(view.student().graduationYear(),
                "graduation_year 为 NULL 应回读 null(修复前 wasNull 误判列,读成 0)");
        assertEquals("2024级", view.student().grade(), "其余字段读回不受影响");
        StudentService.ProfileView own = svc.getProfileView(studentSession(), studentId);
        assertEquals(2028, own.student().graduationYear(), "非 NULL 年份读回真实值(对照)");
    }

    // ------------------------------------------------------------ ST-11 事务完整性

    @Test
    @Order(6)
    @DisplayName("ST-11:代维护中段失败 → 经历数据与 PROFILE_MAINTENANCE 审计同事务全回滚")
    void adminMaintenanceMidTransactionRollback() {
        long experiencesBefore = DbFixture.count("student_experiences",
                "WHERE student_id = " + studentId);
        long auditsBefore = maintenanceAudits();
        TransactionManager tx = new TransactionManager(DbFixture.manager());
        ExperienceDao experienceDao = new ExperienceDao(DbFixture.manager());
        AuditLogDao auditLogDao = new AuditLogDao(DbFixture.manager());
        IllegalStateException boom = assertThrows(IllegalStateException.class,
                () -> tx.inTransaction(conn -> {
                    experienceDao.insert(conn, studentId, "回滚公司", "回滚岗",
                            "2026-04-01", "2026-04-30", "回滚经历描述");
                    auditLogDao.insert(conn, adminUser, "PROFILE_MAINTENANCE",
                            "student", studentId, "{\"action\":\"SAVE_EXPERIENCE\"}");
                    throw new IllegalStateException("模拟代维护事务中段失败");
                }),
                "事务中段异常应原样上抛(RuntimeException 口径)");
        assertEquals("模拟代维护事务中段失败", boom.getMessage(), "异常不被吞掉");
        assertEquals(experiencesBefore, DbFixture.count("student_experiences",
                "WHERE student_id = " + studentId), "中段失败 → 经历数据全回滚(无半截行)");
        assertEquals(auditsBefore, maintenanceAudits(),
                "中段失败 → PROFILE_MAINTENANCE 审计同事务全回滚(同生共死)");
    }

    // ------------------------------------------------------------ 失败回读兜底

    @Test
    @Order(7)
    @DisplayName("SQL 失败口径:同事务数据+审计后抛 SQLException → 回滚并包装 DataAccessException")
    void sqlFailureRollsBackAndWraps() {
        long experiencesBefore = DbFixture.count("student_experiences",
                "WHERE student_id = " + studentId);
        TransactionManager tx = new TransactionManager(DbFixture.manager());
        ExperienceDao experienceDao = new ExperienceDao(DbFixture.manager());
        AuditLogDao auditLogDao = new AuditLogDao(DbFixture.manager());
        DataAccessException wrapped = assertThrows(DataAccessException.class,
                () -> tx.inTransaction(conn -> {
                    experienceDao.insert(conn, studentId, "裹错公司", "裹错岗",
                            "2026-05-01", "2026-05-31", "裹错经历");
                    auditLogDao.insert(conn, adminUser, "PROFILE_MAINTENANCE",
                            "student", studentId, "{\"action\":\"X\"}");
                    throw new java.sql.SQLException("模拟 JDBC 失败");
                }),
                "SQLException 应包装为 DataAccessException(D.10)");
        assertTrue(wrapped.getMessage().contains("系统繁忙"),
                "DataAccessException 文案可读: " + wrapped.getMessage());
        assertEquals(experiencesBefore, DbFixture.count("student_experiences",
                "WHERE student_id = " + studentId), "SQL 失败同样全回滚");
    }

    // ------------------------------------------------------------ 装配与会话

    private static StudentService service() {
        ConnectionManager m = DbFixture.manager();
        return new StudentService(new AccessService(new UserDao(m), new StudentDao(m)),
                new TransactionManager(m), new StudentDao(m), new MajorDao(m),
                new StudentSkillDao(m), new SkillDao(m), new ProjectDao(m),
                new ExperienceDao(m), new CertificateDao(m), new CareerPreferenceDao(m),
                new JobCategoryDao(m), new AuditLogDao(m));
    }

    private static Session studentSession() {
        return new Session(studentUser, "t-fixstu", Role.STUDENT, "回归生");
    }

    private static Session otherSession() {
        return new Session(otherUser, "t-fixoth", Role.STUDENT, "同窗乙");
    }

    private static Session teacherSession() {
        return new Session(teacherUser, "t-fixtea", Role.ADVISOR, "回归师");
    }

    private static Session adminSession() {
        return new Session(adminUser, "t-fixadm", Role.ADMIN, "回归管");
    }

    // ------------------------------------------------------------ 数据与审计助手

    private static long latestExperienceId() {
        return DbFixture.queryLong("SELECT MAX(id) FROM student_experiences"
                + " WHERE student_id = " + studentId);
    }

    private static long maintenanceAudits() {
        return DbFixture.count("audit_logs",
                "WHERE action = 'PROFILE_MAINTENANCE' AND entity_id = " + studentId);
    }

    /** 断言最新一条 PROFILE_MAINTENANCE 审计 detail.action = SAVE_EXPERIENCE 且结构完整。 */
    private static void assertLatestSaveExperienceAudit(long expectedCount) {
        String detail = DbFixture.queryString(
                "SELECT detail FROM audit_logs WHERE action = 'PROFILE_MAINTENANCE'"
                        + " AND entity_id = " + studentId + " ORDER BY id DESC LIMIT 1");
        Map<String, Object> map = JsonUtils.readMap(detail);
        assertEquals("SAVE_EXPERIENCE", map.get("action"), "子项 action 进 detail");
        assertEquals("ADMIN", map.get("operatorRole"), "操作者角色 ADMIN");
        assertEquals("t-fixadm", map.get("operator"), "操作者用户名进 detail");
        assertEquals(studentId, ((Number) map.get("studentId")).longValue(),
                "目标学生 id 进 detail");
        assertEquals(expectedCount, maintenanceAudits(), "审计累计条数与操作数一致");
    }
}