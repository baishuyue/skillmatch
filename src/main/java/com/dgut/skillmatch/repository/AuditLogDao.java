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
import java.util.ArrayList;
import java.util.List;

/**
 * 审计日志 DAO:岗位发布/归档/删除、账号启用/停用、
 * 管理员代维护、代生成推荐、AI 辅导(AI_ASSIST)。
 * 审计写入与业务写入共用同一事务(同败同回滚)。
 */
public class AuditLogDao {
    private final ConnectionManager connectionManager;

    public AuditLogDao(ConnectionManager connectionManager) {
        this.connectionManager = connectionManager;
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
}