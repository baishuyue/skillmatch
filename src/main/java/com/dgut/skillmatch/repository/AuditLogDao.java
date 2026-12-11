package com.dgut.skillmatch.repository;

import com.dgut.skillmatch.database.ConnectionManager;
import com.dgut.skillmatch.model.AuditLog;
import com.dgut.skillmatch.util.JdbcTimes;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 审计日志 DAO:岗位发布/归档/删除、账号启用/停用、
 * 管理员代维护、代生成推荐、AI 辅导(AI_ASSIST)。
 * 审计写入与业务写入共用同一事务(同败同回滚)。
 * F-01:管理员审计页的分页/筛选查询(listPage/countByFilter,LEFT JOIN 用户名)。
 */
public class AuditLogDao {
    private final ConnectionManager connectionManager;

    public AuditLogDao(ConnectionManager connectionManager) {
        this.connectionManager = connectionManager;
    }

    /**
     * 审计页筛选条件(F-01):动作/操作人/时间范围。
     * 时间语义:created_at ∈ [from, toExclusive),toExclusive 为排他上界
     * (按日选择时为「结束日期+1 天的零点」),避免 23:59:59 边界漏计。
     */
    public record AuditLogFilter(String action, Long userId,
                                  LocalDateTime from, LocalDateTime toExclusive) {
    }

    /** 审计页行:审计条目 + 操作人用户名(LEFT JOIN,user_id 可为空)。 */
    public record AuditLogView(AuditLog log, String username) {
    }

    public void insert(Connection conn, Long userId, String action, String entityType,
                      Long entityId, String detailJson) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO audit_logs (user_id, action, entity_type, entity_id, detail) "
                        + "VALUES (?, ?, ?, ?, ?)")) {
            if (userId == null) {
                ps.setNull(1, Types.BIGINT);
            } else {
                ps.setLong(1, userId);
            }
            ps.setString(2, action);
            ps.setString(3, entityType);
            if (entityId == null) {
                ps.setNull(4, Types.BIGINT);
            } else {
                ps.setLong(4, entityId);
            }
            ps.setString(5, detailJson);
            ps.executeUpdate();
        }
    }

    public List<AuditLog> listRecent(int limit) {
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT id, user_id, action, entity_type, entity_id, detail, created_at "
                            + "FROM audit_logs ORDER BY created_at DESC, id DESC LIMIT ?")) {
                ps.setInt(1, Math.max(1, limit));
                try (ResultSet rs = ps.executeQuery()) {
                    List<AuditLog> list = new ArrayList<>();
                    while (rs.next()) {
                        list.add(new AuditLog(rs.getLong("id"),
                                (Long) rs.getObject("user_id", Long.class),
                                rs.getString("action"), rs.getString("entity_type"),
                                (Long) rs.getObject("entity_id", Long.class),
                                rs.getString("detail"), JdbcTimes.getDateTime(rs, "created_at")));
                    }
                    return list;
                }
            }
        });
    }

    public int countAll() {
        return connectionManager.withConn(conn -> {
            try (Statement st = conn.createStatement();
                 ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM audit_logs")) {
                rs.next();
                return rs.getInt(1);
            }
        });
    }

    /** F-01:按筛选条件计数(分页总数)。 */
    public long countByFilter(AuditLogFilter filter) {
        List<Object> params = new ArrayList<>();
        String where = where(filter, params);
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT COUNT(*) FROM audit_logs a" + where)) {
                bind(ps, params);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    return rs.getLong(1);
                }
            }
        });
    }

    /** F-01:分页查询(时间倒序),操作人用户名一并带出。 */
    public List<AuditLogView> listPage(AuditLogFilter filter, int offset, int limit) {
        List<Object> params = new ArrayList<>();
        String where = where(filter, params);
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT a.id, a.user_id, a.action, a.entity_type, a.entity_id, "
                            + "a.detail, a.created_at, u.username "
                            + "FROM audit_logs a LEFT JOIN users u ON u.id = a.user_id"
                            + where
                            + " ORDER BY a.created_at DESC, a.id DESC LIMIT ? OFFSET ?")) {
                bind(ps, params);
                ps.setInt(params.size() + 1, Math.max(1, limit));
                ps.setInt(params.size() + 2, Math.max(0, offset));
                try (ResultSet rs = ps.executeQuery()) {
                    List<AuditLogView> list = new ArrayList<>();
                    while (rs.next()) {
                        list.add(new AuditLogView(new AuditLog(rs.getLong("id"),
                                (Long) rs.getObject("user_id", Long.class),
                                rs.getString("action"), rs.getString("entity_type"),
                                (Long) rs.getObject("entity_id", Long.class),
                                rs.getString("detail"),
                                JdbcTimes.getDateTime(rs, "created_at")),
                                rs.getString("username")));
                    }
                    return list;
                }
            }
        });
    }

    /** F-01:数据里实际出现过的动作列表(筛选下拉用)。 */
    public List<String> listDistinctActions() {
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT DISTINCT action FROM audit_logs ORDER BY action")) {
                try (ResultSet rs = ps.executeQuery()) {
                    List<String> actions = new ArrayList<>();
                    while (rs.next()) {
                        actions.add(rs.getString(1));
                    }
                    return actions;
                }
            }
        });
    }

    /** 动态筛选:按条件拼 WHERE 与参数列表(动作/操作人/时间范围)。 */
    private static String where(AuditLogFilter filter, List<Object> params) {
        StringBuilder sb = new StringBuilder(" WHERE 1=1");
        if (filter.action() != null && !filter.action().isBlank()) {
            sb.append(" AND a.action = ?");
            params.add(filter.action());
        }
        if (filter.userId() != null) {
            sb.append(" AND a.user_id = ?");
            params.add(filter.userId());
        }
        if (filter.from() != null) {
            sb.append(" AND a.created_at >= ?");
            params.add(filter.from());
        }
        if (filter.toExclusive() != null) {
            sb.append(" AND a.created_at < ?");
            params.add(filter.toExclusive());
        }
        return sb.toString();
    }

    private static void bind(PreparedStatement ps, List<Object> params) throws SQLException {
        for (int i = 0; i < params.size(); i++) {
            ps.setObject(i + 1, params.get(i));
        }
    }
}