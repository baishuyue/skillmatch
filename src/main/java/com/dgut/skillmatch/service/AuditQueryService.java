package com.dgut.skillmatch.service;

import com.dgut.skillmatch.database.TransactionManager;
import com.dgut.skillmatch.model.LlmLog;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.repository.AuditLogDao;
import com.dgut.skillmatch.repository.AuditLogDao.AuditLogFilter;
import com.dgut.skillmatch.repository.AuditLogDao.AuditLogView;
import com.dgut.skillmatch.repository.LlmLogDao;
import com.dgut.skillmatch.repository.LlmLogDao.LlmDailyUsage;
import com.dgut.skillmatch.repository.LlmLogDao.LlmLogFilter;
import com.dgut.skillmatch.repository.LlmLogDao.LlmUserUsage;
import com.dgut.skillmatch.util.JsonUtils;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 审计与 AI 用量查询服务(F-01):仅管理员(AUTH-004)。
 * 审计日志:动作/操作人/时间范围筛选 + 服务端 LIMIT/OFFSET 分页;
 * AI 用量:明细(同一筛选)+ 按日聚合 + 按用户聚合。
 * 查看/导出本身也写审计(AUDIT_LOG_VIEW/AUDIT_LOG_EXPORT、
 * LLM_USAGE_VIEW/LLM_USAGE_EXPORT)——审计页自身不留盲区;
 * 审计 detail 只记筛选条件与行数,不含口令哈希/API Key/
 * prompt/响应正文/简历原文(数据本身也不含这些字段)。
 */
public class AuditQueryService {
    /** 导出行数上限(防止全表拉取;页面提示「最多导出前 1000 条」)。 */
    public static final int EXPORT_MAX_ROWS = 1000;
    private static final int MAX_PAGE_SIZE = 200;

    private final AccessService access;
    private final TransactionManager tx;
    private final AuditLogDao auditLogDao;
    private final LlmLogDao llmLogDao;
    private final ExportAuditService exportAudit;

    public AuditQueryService(AccessService access, TransactionManager tx,
                              AuditLogDao auditLogDao, LlmLogDao llmLogDao,
                              ExportAuditService exportAudit) {
        this.access = access;
        this.tx = tx;
        this.auditLogDao = auditLogDao;
        this.llmLogDao = llmLogDao;
        this.exportAudit = exportAudit;
    }

    // ------------------------------------------------------------ 审计日志

    /** 审计日志分页查询:总数 + 当前页行(时间倒序)。每次查看写审计 AUDIT_LOG_VIEW。 */
    public AuditLogPage listAuditLogs(Session session, AuditLogFilter filter,
                                       int page, int pageSize) {
        access.requireRole(session, Role.ADMIN);
        AuditLogFilter safe = filter == null ? emptyAuditFilter() : filter;
        int size = clampPageSize(pageSize);
        int offset = offset(page, size);
        long total = auditLogDao.countByFilter(safe);
        List<AuditLogView> rows = auditLogDao.listPage(safe, offset, size);
        writeViewAudit(session, "AUDIT_LOG_VIEW", "audit_logs",
                auditDetail(safe, total));
        return new AuditLogPage(total, rows);
    }

    /** 审计日志导出(当前筛选,最多 {@link #EXPORT_MAX_ROWS} 条)。写审计 AUDIT_LOG_EXPORT。 */
    public List<AuditLogView> exportAuditLogs(Session session, AuditLogFilter filter) {
        access.requireRole(session, Role.ADMIN);
        AuditLogFilter safe = filter == null ? emptyAuditFilter() : filter;
        List<AuditLogView> rows = auditLogDao.listPage(safe, 0, EXPORT_MAX_ROWS);
        Map<String, Object> detail = auditDetail(safe, rows.size());
        detail.put("maxRows", EXPORT_MAX_ROWS);
        exportAudit.logExport(session, "AUDIT_LOG_EXPORT", "audit_logs", null, detail);
        return rows;
    }

    /** 审计动作筛选下拉:数据里实际出现过的动作(去重升序;不写查看审计)。 */
    public List<String> listAuditActions(Session session) {
        access.requireRole(session, Role.ADMIN);
        return auditLogDao.listDistinctActions();
    }

    // ------------------------------------------------------------ AI 用量

    /** AI 用量一屏数据:明细分页 + 按日聚合 + 按用户聚合(同一筛选)。查看写审计 LLM_USAGE_VIEW。 */
    public LlmUsageSummary llmUsage(Session session, LlmLogFilter filter,
                                    int page, int pageSize) {
        access.requireRole(session, Role.ADMIN);
        LlmLogFilter safe = filter == null ? emptyLlmFilter() : filter;
        int size = clampPageSize(pageSize);
        int offset = offset(page, size);
        long total = llmLogDao.countByFilter(safe);
        List<LlmLog> logs = llmLogDao.listPage(safe, offset, size);
        List<LlmDailyUsage> daily = llmLogDao.dailyUsage(safe);
        List<LlmUserUsage> byUser = llmLogDao.usageByUser(safe);
        writeViewAudit(session, "LLM_USAGE_VIEW", "llm_logs",
                llmDetail(safe, total));
        return new LlmUsageSummary(total, logs, daily, byUser);
    }

    /** AI 用量明细导出(当前筛选,最多 {@link #EXPORT_MAX_ROWS} 条)。写审计 LLM_USAGE_EXPORT。 */
    public List<LlmLog> exportLlmLogs(Session session, LlmLogFilter filter) {
        access.requireRole(session, Role.ADMIN);
        LlmLogFilter safe = filter == null ? emptyLlmFilter() : filter;
        List<LlmLog> rows = llmLogDao.listPage(safe, 0, EXPORT_MAX_ROWS);
        Map<String, Object> detail = llmDetail(safe, rows.size());
        detail.put("maxRows", EXPORT_MAX_ROWS);
        exportAudit.logExport(session, "LLM_USAGE_EXPORT", "llm_logs", null, detail);
        return rows;
    }

    // ------------------------------------------------------------ 结果与审计辅助

    /** 审计日志分页结果:总数 + 当前页行。 */
    public record AuditLogPage(long total, List<AuditLogView> rows) {
    }

    /** AI 用量一屏:明细总数 + 当前页明细 + 按日聚合 + 按用户聚合。 */
    public record LlmUsageSummary(long total, List<LlmLog> logs,
                                   List<LlmDailyUsage> daily,
                                   List<LlmUserUsage> byUser) {
    }

    /** 查看/导出审计写入(单条语句独立事务,失败即抛、不影响查询结果)。 */
    private void writeViewAudit(Session session, String action, String entityType,
                                Map<String, Object> detail) {
        tx.inTransaction(conn -> {
            auditLogDao.insert(conn, session.userId(), action, entityType, null,
                    JsonUtils.toJson(detail));
            return null;
        });
    }

    /** 审计筛选条件 → 审计 detail(条件 + 命中行数;不含数据正文)。 */
    private static Map<String, Object> auditDetail(AuditLogFilter filter, long count) {
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("action", "VIEW");
        detail.put("filterAction", filter.action());
        detail.put("filterUserId", filter.userId());
        detail.put("from", filter.from() == null ? null : filter.from().toString());
        detail.put("toExclusive", filter.toExclusive() == null ? null
                : filter.toExclusive().toString());
        detail.put("resultCount", count);
        return detail;
    }

    /** AI 用量筛选条件 → 审计 detail(条件 + 命中行数)。 */
    private static Map<String, Object> llmDetail(LlmLogFilter filter, long count) {
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("action", "VIEW");
        detail.put("filterUserId", filter.userId());
        detail.put("from", filter.from() == null ? null : filter.from().toString());
        detail.put("toExclusive", filter.toExclusive() == null ? null
                : filter.toExclusive().toString());
        detail.put("resultCount", count);
        return detail;
    }

    private static AuditLogFilter emptyAuditFilter() {
        return new AuditLogFilter(null, null, null, null);
    }

    private static LlmLogFilter emptyLlmFilter() {
        return new LlmLogFilter(null, null, null);
    }

    private static int clampPageSize(int pageSize) {
        return Math.min(Math.max(1, pageSize), MAX_PAGE_SIZE);
    }

    /** 页码(1 起)→ OFFSET;页码越界由调用方经总数/按钮禁用控制。 */
    private static int offset(int page, int pageSize) {
        return Math.max(0, (Math.max(1, page) - 1)) * pageSize;
    }
}