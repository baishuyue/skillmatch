package com.dgut.skillmatch.service;

import com.dgut.skillmatch.DbFixture;
import com.dgut.skillmatch.database.ConnectionManager;
import com.dgut.skillmatch.database.TransactionManager;
import com.dgut.skillmatch.exception.AuthorizationException;
import com.dgut.skillmatch.exception.ValidationException;
import com.dgut.skillmatch.model.EmploymentType;
import com.dgut.skillmatch.model.RemotePreference;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.repository.AuditLogDao;
import com.dgut.skillmatch.repository.JobAlertDao;
import com.dgut.skillmatch.repository.JobCategoryDao;
import com.dgut.skillmatch.repository.StudentDao;
import com.dgut.skillmatch.repository.UserDao;
import com.dgut.skillmatch.service.JobAlertService.AlertConditions;
import com.dgut.skillmatch.service.JobAlertService.AlertView;
import com.dgut.skillmatch.service.JobAlertService.SaveResult;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 岗位订阅服务集成测试(F-04):
 * 幂等保存(同用户同条件指向已有订阅)+ 首页提醒计数语义
 * (只数订阅后发布、满足全部条件的已发布岗位)+ 越权防护
 * (别人的订阅不可见不可改;非学生角色 AUTH-004)+ 输入校验 + 审计留痕。
 *
 * <p>夹具用户名 t- 前缀(wipeTestRows 清理);岗位按标题前缀 t-f04-
 * 在 @AfterAll 自清(沿用各服务测试的既有做法);
 * 每个用例用独占城市,计数断言不依赖执行顺序与残留岗位。
 */
class JobAlertServiceTest {
    private static final String JOB_TITLE = "t-f04-计数岗位";
    /** 种子字典类别(1-10);本类例内类别取 1,「类别不符」对照取 2。 */
    private static final long CATEGORY_ID = 1L;
    private static final long OTHER_CATEGORY_ID = 2L;

    private static long stuId;
    private static long stu2Id;
    private static long teaId;
    private static Session stuSession;
    private static Session stu2Session;
    private static Session teaSession;

    @BeforeAll
    static void seedFixture() {
        DbFixture.wipeTestRows();
        stuId = DbFixture.insertTestUser("t-f04stu", Role.STUDENT, "订阅生");
        stu2Id = DbFixture.insertTestUser("t-f04stu2", Role.STUDENT, "订阅生2");
        teaId = DbFixture.insertTestUser("t-f04tea", Role.ADVISOR, "订阅师");
        stuSession = new Session(stuId, "t-f04stu", Role.STUDENT, "订阅生");
        stu2Session = new Session(stu2Id, "t-f04stu2", Role.STUDENT, "订阅生2");
        teaSession = new Session(teaId, "t-f04tea", Role.ADVISOR, "订阅师");
    }

    @AfterAll
    static void cleanUp() {
        // 岗位不带 t- 用户痕迹,沿用各服务测试的做法按标题前缀自清。
        DbFixture.manager().withConn(conn -> {
            DbFixture.guard(conn);
            try (Statement st = conn.createStatement()) {
                st.execute("DELETE FROM jobs WHERE title LIKE 't-f04-%'");
            }
            return null;
        });
        DbFixture.wipeTestRows();
    }

    // ------------------------------------------------------------ 幂等保存

    @Test
    @DisplayName("F-04 幂等保存:同条件再保存返回已有订阅且不新增行;停用过的订阅也算已订阅")
    void saveIsIdempotentForSameConditions() {
        JobAlertService svc = service();
        AlertConditions conditions = new AlertConditions(CATEGORY_ID, "幂等城",
                4000, 8000, EmploymentType.INTERNSHIP, RemotePreference.REMOTE);
        SaveResult first = svc.save(stuSession, conditions);
        assertTrue(first.created(), "首次保存新建订阅");
        assertEquals(1, alertCount("幂等城"), "首次保存一行");

        SaveResult second = svc.save(stuSession, conditions);
        assertFalse(second.created(), "同条件再保存幂等命中已有订阅");
        assertEquals(first.alertId(), second.alertId(), "命中返回同一个订阅 id");
        assertEquals(1, alertCount("幂等城"), "幂等保存不另起一行");

        AlertView saved = viewOf(svc, first.alertId());
        assertEquals(CATEGORY_ID, saved.alert().categoryId().longValue());
        assertEquals("幂等城", saved.alert().city());
        assertEquals(4000, saved.alert().salaryMin().intValue());
        assertEquals(8000, saved.alert().salaryMax().intValue());
        assertEquals(EmploymentType.INTERNSHIP, saved.alert().employmentType());
        assertEquals(RemotePreference.REMOTE, saved.alert().remotePreference());
        assertTrue(saved.alert().enabled(), "新订阅默认启用");

        // 停用过的订阅也算「已订阅」:不复活、不另起一行。
        svc.setEnabled(stuSession, first.alertId(), false);
        SaveResult third = svc.save(stuSession, conditions);
        assertFalse(third.created(), "停用过的订阅重复保存仍指向它");
        assertEquals(first.alertId(), third.alertId());

        // 不同条件 → 新行。
        SaveResult other = svc.save(stuSession,
                new AlertConditions(null, "幂等城2", null, null, null, null));
        assertTrue(other.created(), "不同条件保存新建订阅");
        assertEquals(2, alertCount("幂等城") + alertCount("幂等城2"),
                "两套条件各一行");
    }

    // ------------------------------------------------------------ 提醒计数

    @Test
    @DisplayName("F-04 提醒计数:只数订阅之后发布的、满足全部条件的已发布岗位")
    void reminderCountsMatchingNewJobsOnly() {
        JobAlertService svc = service();
        SaveResult saved = svc.save(stuSession,
                new AlertConditions(CATEGORY_ID, "订阅测试城", 4000, 8000,
                        EmploymentType.INTERNSHIP, RemotePreference.REMOTE));
        LocalDateTime createdAt = alertCreatedAt(saved.alertId());

        // 计入:订阅后发布的精确匹配。
        insertJob("订阅测试城", CATEGORY_ID, 5000, 7000, "INTERNSHIP", "REMOTE",
                "PUBLISHED", createdAt.plusMinutes(5));
        // 计入:用工 BOTH 与订阅类型兼容(与岗位库筛选同语义)。
        insertJob("订阅测试城", CATEGORY_ID, 5000, 7000, "BOTH", "REMOTE",
                "PUBLISHED", createdAt.plusMinutes(6));
        // 不计入:订阅之前发布。
        insertJob("订阅测试城", CATEGORY_ID, 5000, 7000, "INTERNSHIP", "REMOTE",
                "PUBLISHED", createdAt.minusDays(1));
        // 不计入:城市不符。
        insertJob("邻城", CATEGORY_ID, 5000, 7000, "INTERNSHIP", "REMOTE",
                "PUBLISHED", createdAt.plusMinutes(7));
        // 不计入:类别不符。
        insertJob("订阅测试城", OTHER_CATEGORY_ID, 5000, 7000, "INTERNSHIP", "REMOTE",
                "PUBLISHED", createdAt.plusMinutes(8));
        // 不计入:薪资无交集(10-12k 与 4-8k 不相交)。
        insertJob("订阅测试城", CATEGORY_ID, 10000, 12000, "INTERNSHIP", "REMOTE",
                "PUBLISHED", createdAt.plusMinutes(9));
        // 不计入:用工不符(全职)。
        insertJob("订阅测试城", CATEGORY_ID, 5000, 7000, "FULL_TIME", "REMOTE",
                "PUBLISHED", createdAt.plusMinutes(10));
        // 不计入:办公不符(到岗)。
        insertJob("订阅测试城", CATEGORY_ID, 5000, 7000, "INTERNSHIP", "ONSITE",
                "PUBLISHED", createdAt.plusMinutes(11));
        // 不计入:已归档。
        insertJob("订阅测试城", CATEGORY_ID, 5000, 7000, "INTERNSHIP", "REMOTE",
                "ARCHIVED", createdAt.plusMinutes(12));

        AlertView target = viewOf(svc, saved.alertId());
        assertEquals(2, target.newMatchCount(),
                "只数 2 个:订阅后发布的精确匹配 + 用工 BOTH 兼容匹配");
    }

    @Test
    @DisplayName("F-04 停用订阅:订阅行保留但 newMatchCount=0(不参与首页提醒)")
    void disabledAlertsDoNotCount() {
        JobAlertService svc = service();
        SaveResult saved = svc.save(stuSession,
                new AlertConditions(null, "停用测试城", null, null, null,
                        RemotePreference.ANY));
        LocalDateTime createdAt = alertCreatedAt(saved.alertId());
        insertJob("停用测试城", CATEGORY_ID, null, null, "INTERNSHIP", "REMOTE",
                "PUBLISHED", createdAt.plusMinutes(5));

        AlertView before = viewOf(svc, saved.alertId());
        assertTrue(before.alert().enabled(), "保存后默认启用");
        assertEquals(1, before.newMatchCount(), "启用时能数到该城 1 个新岗位");

        svc.setEnabled(stuSession, saved.alertId(), false);
        AlertView after = viewOf(svc, saved.alertId());
        assertFalse(after.alert().enabled(), "停用后订阅行仍在列表里");
        assertEquals(0, after.newMatchCount(), "停用订阅不计数");
    }

    // ------------------------------------------------------------ 越权与校验

    @Test
    @DisplayName("F-04 越权:别人的订阅不可见不可改(AUTH-005),非学生角色 AUTH-004")
    void othersSubscriptionsInvisibleAndUnmodifiable() {
        JobAlertService svc = service();
        SaveResult others = svc.save(stu2Session,
                new AlertConditions(CATEGORY_ID, "他人订阅城", null, null, null, null));

        List<AlertView> mine = svc.myAlerts(stuSession);
        assertTrue(mine.stream().noneMatch(v -> v.alert().id() == others.alertId()),
                "别人的订阅不出现在我的列表里(列表天然只查本人)");

        AuthorizationException cancelDenied = assertThrows(AuthorizationException.class,
                () -> svc.cancel(stuSession, others.alertId()),
                "取消别人的订阅 → AUTH-005");
        assertEquals("AUTH-005", cancelDenied.getErrorCode());
        AuthorizationException toggleDenied = assertThrows(AuthorizationException.class,
                () -> svc.setEnabled(stuSession, others.alertId(), false),
                "启停别人的订阅 → AUTH-005");
        assertEquals("AUTH-005", toggleDenied.getErrorCode());

        AuthorizationException listDenied = assertThrows(AuthorizationException.class,
                () -> svc.myAlerts(teaSession), "我的订阅仅学生可见");
        assertEquals("AUTH-004", listDenied.getErrorCode());
        AuthorizationException saveDenied = assertThrows(AuthorizationException.class,
                () -> svc.save(teaSession,
                        new AlertConditions(null, null, null, null, null, null)),
                "老师代学生保存订阅 → AUTH-004(订阅是本人功能)");
        assertEquals("AUTH-004", saveDenied.getErrorCode());
    }

    @Test
    @DisplayName("F-04 保存校验:薪资上下限、城市长度、类别存在性")
    void saveValidatesInputs() {
        JobAlertService svc = service();
        assertThrows(ValidationException.class,
                () -> svc.save(stuSession,
                        new AlertConditions(null, null, 8000, 4000, null, null)),
                "薪资下限大于上限 → 拒绝");
        assertThrows(ValidationException.class,
                () -> svc.save(stuSession,
                        new AlertConditions(null, "城", null, null, null, null)),
                "城市过短 → 拒绝");
        assertThrows(ValidationException.class,
                () -> svc.save(stuSession,
                        new AlertConditions(999_999L, null, null, null, null, null)),
                "类别不存在 → 拒绝(外键前先给业务提示)");
    }

    // ------------------------------------------------------------ 审计留痕

    @Test
    @DisplayName("F-04 审计:保存/启停/取消各写一条(JOB_ALERT_SAVE/TOGGLE/CANCEL)")
    void saveToggleCancelAreAudited() {
        JobAlertService svc = service();
        long savesBefore = auditCount("JOB_ALERT_SAVE");
        SaveResult saved = svc.save(stuSession,
                new AlertConditions(null, "审计订阅城", null, null, null, null));
        assertEquals(savesBefore + 1, auditCount("JOB_ALERT_SAVE"),
                "新建订阅写 JOB_ALERT_SAVE");

        long togglesBefore = auditCount("JOB_ALERT_TOGGLE");
        svc.setEnabled(stuSession, saved.alertId(), false);
        assertEquals(togglesBefore + 1, auditCount("JOB_ALERT_TOGGLE"),
                "启停订阅写 JOB_ALERT_TOGGLE");

        long cancelsBefore = auditCount("JOB_ALERT_CANCEL");
        svc.cancel(stuSession, saved.alertId());
        assertEquals(cancelsBefore + 1, auditCount("JOB_ALERT_CANCEL"),
                "取消订阅写 JOB_ALERT_CANCEL");
        assertTrue(svc.myAlerts(stuSession).stream()
                        .noneMatch(v -> v.alert().id() == saved.alertId()),
                "取消后列表里没有该订阅");
    }

    // ------------------------------------------------------------ 工厂与夹具助手

    private static JobAlertService service() {
        ConnectionManager manager = DbFixture.manager();
        TransactionManager tx = new TransactionManager(manager);
        AccessService access = new AccessService(new UserDao(manager),
                new StudentDao(manager));
        return new JobAlertService(access, tx, new JobAlertDao(manager),
                new JobCategoryDao(manager), new AuditLogDao(manager));
    }

    /** 本用户名下某城市的订阅行数(用例间独占城市,断言不依赖执行顺序)。 */
    private static long alertCount(String city) {
        return DbFixture.queryLong("SELECT COUNT(*) FROM job_alerts"
                + " WHERE user_id = " + stuId + " AND city = '" + city + "'");
    }

    private static long auditCount(String action) {
        return DbFixture.queryLong("SELECT COUNT(*) FROM audit_logs"
                + " WHERE action = '" + action + "' AND user_id = " + stuId);
    }

    /** 我的订阅列表里取指定 id 的行。 */
    private static AlertView viewOf(JobAlertService svc, long alertId) {
        return svc.myAlerts(stuSession).stream()
                .filter(v -> v.alert().id() == alertId)
                .findFirst().orElseThrow();
    }

    private static LocalDateTime alertCreatedAt(long alertId) {
        return DbFixture.manager().withConn(conn -> {
            DbFixture.guard(conn);
            try (Statement st = conn.createStatement();
                 ResultSet rs = st.executeQuery(
                         "SELECT created_at FROM job_alerts WHERE id = " + alertId)) {
                rs.next();
                return rs.getTimestamp(1).toLocalDateTime();
            }
        });
    }

    /**
     * 直插一条岗位(F-04 计数用例):title 前缀 t-f04- 便于 @AfterAll 自清,
     * 其余列取合法最小值;salary/publishedAt 由用例控制提醒口径。
     */
    private static long insertJob(String city, long categoryId, Integer salaryMin,
                                   Integer salaryMax, String employment, String workMode,
                                   String status, LocalDateTime publishedAt) {
        return DbFixture.manager().withConn(conn -> {
            DbFixture.guard(conn);
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO jobs (title, category_id, company_name, city,"
                            + " salary_min, salary_max, education_requirement,"
                            + " description, employment_type, work_mode, status,"
                            + " published_at) VALUES (?, ?, ?, ?, ?, ?, 'BACHELOR', ?,"
                            + " ?, ?, ?, ?)",
                    Statement.RETURN_GENERATED_KEYS)) {
                ps.setString(1, JOB_TITLE);
                ps.setLong(2, categoryId);
                ps.setString(3, "计数测试单位");
                ps.setString(4, city);
                ps.setObject(5, salaryMin);
                ps.setObject(6, salaryMax);
                ps.setString(7, "F-04 提醒计数用测试岗位描述");
                ps.setString(8, employment);
                ps.setString(9, workMode);
                ps.setString(10, status);
                ps.setTimestamp(11,
                        publishedAt == null ? null : Timestamp.valueOf(publishedAt));
                ps.executeUpdate();
                try (ResultSet rs = ps.getGeneratedKeys()) {
                    rs.next();
                    return rs.getLong(1);
                }
            }
        });
    }
}