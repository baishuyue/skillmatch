package com.dgut.skillmatch.repository;

import com.dgut.skillmatch.database.ConnectionManager;
import com.dgut.skillmatch.model.AiScene;
import com.dgut.skillmatch.model.LlmLog;
import com.dgut.skillmatch.model.LlmStatus;
import com.dgut.skillmatch.util.JdbcTimes;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * 大模型调用日志 DAO(只记元数据,不记 prompt/响应正文与 API Key)。
 * 插入不与业务事务绑定(LLM 调用在事务外)。
 */
public class LlmLogDao {
    private final ConnectionManager connectionManager;

    public LlmLogDao(ConnectionManager connectionManager) {
        this.connectionManager = connectionManager;
    }

    public void insert(Long userId, AiScene scene, String model, LlmStatus status,
                      Integer promptTokens, Integer completionTokens, Integer durationMs,
                      String errorCode) {
        connectionManager.withConn((ConnectionManager.SqlConsumer<Connection>) conn
                -> insertWith(conn, userId, scene, model, status, promptTokens,
                completionTokens, durationMs, errorCode));
    }

    /** 与审计日志同事务写入(老师/管理员 AI 辅导场景)。 */
    public void insertWith(Connection conn, Long userId, AiScene scene, String model,
                           LlmStatus status, Integer promptTokens, Integer completionTokens,
                           Integer durationMs, String errorCode) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO llm_logs (user_id, scene, model, status, prompt_tokens, "
                        + "completion_tokens, duration_ms, error_code) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?)")) {
            if (userId == null) {
                ps.setNull(1, Types.BIGINT);
            } else {
                ps.setLong(1, userId);
            }
            ps.setString(2, scene.name());
            ps.setString(3, model);
            ps.setString(4, status.name());
            setNullableInt(ps, 5, promptTokens);
            setNullableInt(ps, 6, completionTokens);
            setNullableInt(ps, 7, durationMs);
            ps.setString(8, errorCode);
            ps.executeUpdate();
        }
    }

    /** 每用户每日调用次数(默认上限 20,可配置)。 */
    public int countTodayByUser(long userId) {
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT COUNT(*) FROM llm_logs WHERE user_id = ? "
                            + "AND created_at >= ?")) {
                ps.setLong(1, userId);
                ps.setObject(2, LocalDate.now().atStartOfDay());
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    return rs.getInt(1);
                }
            }
        });
    }

    public List<LlmLog> listRecent(int limit) {
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT id, user_id, scene, model, status, prompt_tokens, completion_tokens, "
                            + "duration_ms, error_code, created_at FROM llm_logs "
                            + "ORDER BY created_at DESC, id DESC LIMIT ?")) {
                ps.setInt(1, Math.max(1, limit));
                try (ResultSet rs = ps.executeQuery()) {
                    List<LlmLog> list = new ArrayList<>();
                    while (rs.next()) {
                        list.add(new LlmLog(rs.getLong("id"),
                                (Long) rs.getObject("user_id", Long.class),
                                rs.getString("scene"), rs.getString("model"),
                                LlmStatus.valueOf(rs.getString("status")),
                                (Integer) rs.getObject("prompt_tokens", Integer.class),
                                (Integer) rs.getObject("completion_tokens", Integer.class),
                                (Integer) rs.getObject("duration_ms", Integer.class),
                                rs.getString("error_code"),
                                JdbcTimes.getDateTime(rs, "created_at")));
                    }
                    return list;
                }
            }
        });
    }

    private static void setNullableInt(PreparedStatement ps, int index, Integer value)
            throws SQLException {
        if (value == null) {
            ps.setNull(index, Types.INTEGER);
        } else {
            ps.setInt(index, value);
        }
    }
}