package com.dgut.skillmatch.service;

import com.dgut.skillmatch.DbFixture;
import com.dgut.skillmatch.database.ConnectionManager;
import com.dgut.skillmatch.database.TransactionManager;
import com.dgut.skillmatch.exception.AuthorizationException;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.repository.AuditLogDao;
import com.dgut.skillmatch.repository.AuditLogDao.AuditLogFilter;
import com.dgut.skillmatch.repository.LlmLogDao;
import com.dgut.skillmatch.repository.LlmLogDao.LlmLogFilter;
import com.dgut.skillmatch.repository.StudentDao;
import com.dgut.skillmatch.repository.UserDao;
import com.dgut.skillmatch.service.AuditQueryService.AuditLogPage;
import com.dgut.skillmatch.service.AuditQueryService.LlmUsageSummary;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 审计与 AI 用量查询服务集成测试(F-01,final-optimization-plan §5.1):
 * 管理员分页/筛选/时间范围查询 + 查看/导出审计留痕;
 * 学生/老师 → AUTH-004;空筛选空列表;AI 用量按日/按用户聚合 + 明细分页。
 *
 * <p>夹具用户名 t- 前缀(wipeTestRows 清理);精确计数断言均带
 * action + user_id 双过滤,不依赖演示数据与其他用例的审计残留。
 */
class AuditQueryServiceTest {

    private static long admId;
    private static long stuId;
    private static long teaId;
    private static Session admSession;
    private static Session stuSession;
    private static Session teaSession;

    @BeforeAll
    static void seedFixture() {
        DbFixture.wipeTestRows();
        admId = DbFixture.insertTestUser("t-f01adm", Role.ADMIN, "审管员");
        stuId = DbFixture.insertTestUser("t-f01stu", Role.STUDENT, "查询生");
        teaId = DbFixture.insertTestUser("t-f01tea", Role.ADVISOR, "辅导师");
        admSession = new Session(admId, "t-f01adm", Role.ADMIN, "审管员");
        stuSession = new Session(stuId, "t-f01stu", Role.STUDENT, "查询生");
        teaSession = new Session(teaId, "t-f01tea", Role.ADVISOR, "辅导师");

        // 分页素材:adm 名下 25 条 JOB_PUBLISH(2026-12-01 10:00 起每分钟一条)。
        for (int i = 0; i < 25; i++) {
            insertAuditRow(admId, "JOB_PUBLISH", "job", 9000L + i,
                    LocalDateTime.of(2026, 12, 1, 10, 0).plusMinutes(i));
        }
        // 时间范围素材:3 条 JOB_ARCHIVE 分别落在 12-09 / 12-10 / 12-11。
        insertAuditRow(admId, "JOB_ARCHIVE", "job", 9001L,
                LocalDateTime.of(2026, 12, 9, 10, 0));
        insertAuditRow(admId, "JOB_ARCHIVE", "job", 9002L,
                LocalDateTime.of(2026, 12, 10, 10, 0));
        insertAuditRow(admId, "JOB_ARCHIVE", "job", 9003L,
                LocalDateTime.of(2026, 12, 11, 10, 0));
        // AI 用量素材:adm 今天 2 条(成功/失败),学生今天 1 条(降级)+ 昨天 1 条(成功)。
        LocalDate today = LocalDate.now();
        insertLlmRow(admId, "TEST", "demo-model", "SUCCESS", 10, 20, 100, null,
                today.atTime(10, 0));
        insertLlmRow(admId, "TEST", "demo-model", "FAILED", null, null, null, "LLM-002",
                today.atTime(10, 5));
        insertLlmRow(stuId, "SELF", "demo-model", "FALLBACK", null, null, 50, null,
                today.atTime(10, 10));
        insertLlmRow(stuId, "SELF", "demo-model", "SUCCESS", 5, 7, 60, null,
                today.minusDays(1).atTime(10, 0));
    }

    @AfterAll
    static void cleanUp() {
        DbFixture.wipeTestRows();
    }

    // ------------------------------------------------------------ 权限

    @Test
    @DisplayName("F-01 权限:学生/老师访问审计日志、AI 用量、两处导出均 AUTH-004")
    void nonAdminRolesGetAuth004() {
        AuditQueryService svc = service();
        AuditLogFilter auditFilter = new AuditLogFilter(null, null, null, null);
        LlmLogFilter llmFilter = new LlmLogFilter(null, null, null);
        for (Session denied : List.of(stuSession, teaSession)) {
            AuthorizationException auditDenied = assertThrows(AuthorizationException.class,
                    () -> svc.listAuditLogs(denied, auditFilter, 1, 20),
                    "审计日志仅管理员可见");
            assertEquals("AUTH-004", auditDenied.getErrorCode());
            AuthorizationException usageDenied = assertThrows(AuthorizationException.class,
                    () -> svc.llmUsage(denied, llmFilter, 1, 20),
                    "AI 用量同样仅管理员可见");
            assertEquals("AUTH-004", usageDenied.getErrorCode());
            AuthorizationException exportAuditDenied = assertThrows(AuthorizationException.class,
                    () -> svc.exportAuditLogs(denied, auditFilter),
                    "审计日志导出仅管理员");
            assertEquals("AUTH-004", exportAuditDenied.getErrorCode());
            AuthorizationException exportLlmDenied = assertThrows(AuthorizationException.class,
                    () -> svc.exportLlmLogs(denied, llmFilter),
                    "AI 用量明细导出仅管理员");
            assertEquals("AUTH-004", exportLlmDenied.getErrorCode());
        }
    }

    // ------------------------------------------------------------ 审计日志查询

    @Test
    @DisplayName("F-01 分页:总数 25、页大小 20 → 第 1 页 20 条时间倒序、第 2 页 5 条;操作人用户名带出")
    void adminPagingAndDescendingOrder() {
        AuditQueryService svc = service();
        AuditLogFilter filter = new AuditLogFilter("JOB_PUBLISH", admId, null, null);
        AuditLogPage page1 = svc.listAuditLogs(admSession, filter, 1, 20);
        assertEquals(25, page1.total(), "adm 名下 JOB_PUBLISH 共 25 条");
        assertEquals(20, page1.rows().size(), "页大小 20");
        assertEquals(LocalDateTime.of(2026, 12, 1, 10, 24),
                page1.rows().get(0).log().createdAt(), "时间倒序:第一页第一条是最新一条");
        assertEquals("t-f01adm", page1.rows().get(0).username(),
                "操作人用户名经 LEFT JOIN 带出");

        AuditLogPage page2 = svc.listAuditLogs(admSession, filter, 2, 20);
        assertEquals(5, page2.rows().size(), "第二页剩 5 条");
        assertEquals(LocalDateTime.of(2026, 12, 1, 10, 4),
                page2.rows().get(0).log().createdAt(),
                "第二页第一条是第 5 新的记录(offset 20 跳过最新 20 条)");
    }

    @Test
    @DisplayName("F-01 筛选:按操作人/按动作/按时间范围([from, toExclusive) 语义)")
    void filtersByUserActionAndTimeRange() {
        AuditQueryService svc = service();
        AuditLogPage byUser = svc.listAuditLogs(admSession,
                new AuditLogFilter(null, stuId, null, null), 1, 20);
        assertEquals(0, byUser.total(), "夹具中 stu 未写过审计,按操作人过滤为空");
        assertTrue(byUser.rows().isEmpty());

        AuditLogPage byAction = svc.listAuditLogs(admSession,
                new AuditLogFilter("JOB_ARCHIVE", admId, null, null), 1, 20);
        assertEquals(3, byAction.total(), "按动作过滤:3 条 JOB_ARCHIVE");

        AuditLogPage byRange = svc.listAuditLogs(admSession,
                new AuditLogFilter("JOB_ARCHIVE", admId,
                        LocalDateTime.of(2026, 12, 10, 0, 0),
                        LocalDateTime.of(2026, 12, 11, 0, 0)), 1, 20);
        assertEquals(1, byRange.total(), "范围 [12-10 00:00, 12-11 00:00) 只含 12-10 的行");
        assertEquals(LocalDateTime.of(2026, 12, 10, 10, 0),
                byRange.rows().get(0).log().createdAt());
    }

    @Test
    @DisplayName("F-01 空列表:筛选命中为空 → total 0 + 行为空")
    void emptyListWhenFilterMatchesNothing() {
        AuditQueryService svc = service();
        AuditLogPage empty = svc.listAuditLogs(admSession,
                new AuditLogFilter(null, 999_999L, null, null), 1, 20);
        assertEquals(0, empty.total());
        assertTrue(empty.rows().isEmpty(), "没有匹配行时返回空列表");
    }

    // ------------------------------------------------------------ AI 用量

    @Test
    @DisplayName("F-01 AI 用量:按日聚合(总量/成功/降级/失败)+ 按用户聚合 + 明细")
    void llmUsageDailyByUserAndDetail() {
        AuditQueryService svc = service();
        // 全量(夹具 4 条:adm 今天 2 条、stu 今天 1 条 + 昨天 1 条)
        LlmUsageSummary all = svc.llmUsage(admSession,
                new LlmLogFilter(null, null, null), 1, 20);
        assertEquals(4, all.total(), "明细总数 4");
        assertEquals(3, all.daily().get(0).total(), "今天 3 条");
        assertEquals(1, all.daily().get(0).success(), "今天成功 1");
        assertEquals(1, all.daily().get(0).fallback(), "今天降级 1");
        assertEquals(1, all.daily().get(0).failed(), "今天失败 1");
        assertEquals(1, all.daily().get(1).total(), "昨天共 1 条(按日聚合时间倒序,昨天排在今天之后)");
        assertEquals(2, all.byUser().get(0).total(), "adm 与 stu 各 2 条,调用次数多者在前");
        assertEquals(4, all.logs().size(), "第一页装下全部 4 条明细");

        // 按用户过滤(stu 名下)
        LlmUsageSummary ofStudent = svc.llmUsage(admSession,
                new LlmLogFilter(stuId, null, null), 1, 20);
        assertEquals(2, ofStudent.total());
        assertEquals("t-f01stu", ofStudent.byUser().get(0).username(),
                "按用户聚合行带出用户名");
        assertEquals(2, ofStudent.byUser().get(0).total());
        assertEquals(2, ofStudent.daily().size(), "学生调用跨两天");
        assertEquals(1, ofStudent.daily().get(0).fallback(), "今天降级 1");

        // 时间下界:今天零点起 → 排除昨天的行
        LlmUsageSummary todays = svc.llmUsage(admSession,
                new LlmLogFilter(null, LocalDate.now().atStartOfDay(), null), 1, 20);
        assertEquals(3, todays.total(), "from=今天零点只含今天 3 条");
    }

    // ------------------------------------------------------------ 查看/导出审计

    @Test
    @DisplayName("F-01 查看留痕:管理员每次查询写一条 AUDIT_LOG_VIEW / LLM_USAGE_VIEW")
    void viewAuditIsLoggedPerCall() {
        AuditQueryService svc = service();
        long viewsBefore = DbFixture.count("audit_logs",
                "WHERE action='AUDIT_LOG_VIEW' AND user_id=" + admId);
        svc.listAuditLogs(admSession,
                new AuditLogFilter("JOB_PUBLISH", admId, null, null), 1, 20);
        long viewsAfter = DbFixture.count("audit_logs",
                "WHERE action='AUDIT_LOG_VIEW' AND user_id=" + admId);
        assertEquals(viewsBefore + 1, viewsAfter, "审计日志查询本身写一条查看审计");

        long usageBefore = DbFixture.count("audit_logs",
                "WHERE action='LLM_USAGE_VIEW' AND user_id=" + admId);
        svc.llmUsage(admSession, new LlmLogFilter(null, null, null), 1, 20);
        long usageAfter = DbFixture.count("audit_logs",
                "WHERE action='LLM_USAGE_VIEW' AND user_id=" + admId);
        assertEquals(usageBefore + 1, usageAfter, "AI 用量查询同样写一条查看审计");
    }

    @Test
    @DisplayName("F-01 导出留痕:按当前筛选返回行(上限 1000)+ 写导出审计")
    void exportReturnsFilteredRowsAndWritesAudit() {
        AuditQueryService svc = service();
        List<AuditLogDao.AuditLogView> rows = svc.exportAuditLogs(admSession,
                new AuditLogFilter("JOB_PUBLISH", admId, null, null));
        assertEquals(25, rows.size(), "按当前筛选导出全部命中行(未超上限)");
        assertEquals("JOB_PUBLISH", rows.get(0).log().action());
        assertEquals(1, DbFixture.count("audit_logs",
                        "WHERE action='AUDIT_LOG_EXPORT' AND user_id=" + admId),
                "审计日志导出写一条 AUDIT_LOG_EXPORT");

        List<com.dgut.skillmatch.model.LlmLog> llmRows = svc.exportLlmLogs(admSession,
                new LlmLogFilter(null, null, null));
        assertEquals(4, llmRows.size(), "AI 用量明细导出命中全部夹具行");
        assertEquals(1, DbFixture.count("audit_logs",
                        "WHERE action='LLM_USAGE_EXPORT' AND user_id=" + admId),
                "AI 用量导出写一条 LLM_USAGE_EXPORT");
    }

    // ------------------------------------------------------------ 工厂与夹具助手

    private static AuditQueryService service() {
        ConnectionManager manager = DbFixture.manager();
        TransactionManager tx = new TransactionManager(manager);
        AccessService access = new AccessService(new UserDao(manager),
                new StudentDao(manager));
        AuditLogDao auditLogDao = new AuditLogDao(manager);
        LlmLogDao llmLogDao = new LlmLogDao(manager);
        ExportAuditService exportAudit =
                new ExportAuditService(access, tx, auditLogDao);
        return new AuditQueryService(access, tx, auditLogDao, llmLogDao,
                exportAudit);
    }

    /** 定时落一条审计行(detail 为空 JSON 之外的 NULL,行为列表不涉敏感字段)。 */
    private static void insertAuditRow(long userId, String action, String entityType,
                                        long entityId, LocalDateTime createdAt) {
        DbFixture.manager().withConn(conn -> {
            DbFixture.guard(conn);
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO audit_logs (user_id, action, entity_type, entity_id,"
                            + " detail, created_at) VALUES (?, ?, ?, ?, NULL, ?)")) {
                ps.setLong(1, userId);
                ps.setString(2, action);
                ps.setString(3, entityType);
                ps.setLong(4, entityId);
                ps.setTimestamp(5, Timestamp.valueOf(createdAt));
                ps.executeUpdate();
            }
            return null;
        });
    }

    /** 定时落一条 llm_logs 行(元数据,无 prompt/响应正文)。 */
    private static void insertLlmRow(long userId, String scene, String model,
                                     String status, Integer promptTokens,
                                     Integer completionTokens, Integer durationMs,
                                     String errorCode, LocalDateTime createdAt) {
        DbFixture.manager().withConn(conn -> {
            DbFixture.guard(conn);
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO llm_logs (user_id, scene, model, status, prompt_tokens,"
                            + " completion_tokens, duration_ms, error_code, created_at)"
                            + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
                ps.setLong(1, userId);
                ps.setString(2, scene);
                ps.setString(3, model);
                ps.setString(4, status);
                setNullableInt(ps, 5, promptTokens);
                setNullableInt(ps, 6, completionTokens);
                setNullableInt(ps, 7, durationMs);
                ps.setString(8, errorCode);
                ps.setTimestamp(9, Timestamp.valueOf(createdAt));
                ps.executeUpdate();
            }
            return null;
        });
    }

    private static void setNullableInt(PreparedStatement ps, int index, Integer value)
            throws java.sql.SQLException {
        if (value == null) {
            ps.setNull(index, Types.INTEGER);
        } else {
            ps.setInt(index, value);
        }
    }
}