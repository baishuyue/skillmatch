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
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 大模型调用日志 DAO(只记元数据,不记 prompt/响应正文与 API Key)。
 * 插入不与业务事务绑定(LLM 调用在事务外)。
 * F-01:管理员 AI 用量页的分页明细/按日/按用户聚合。
 */
public class LlmLogDao {
    private final ConnectionManager connectionManager;

    public LlmLogDao(ConnectionManager connectionManager) {
        this.connectionManager = connectionManager;
    }

    /**
     * AI 用量页筛选条件(F-01):用户/时间范围。
     * 时间语义:created_at ∈ [from, toExclusive),toExclusive 为排他上界。
     */
    public record LlmLogFilter(Long userId, LocalDateTime from, LocalDateTime toExclusive) {
    }

    /** 按日聚合行:日期/总量/成功/降级/失败。 */
    public record LlmDailyUsage(LocalDate date, long total, long success,
                                 long fallback, long failed) {
    }

    /** 按用户聚合行:用户(可空)/用户名/调用次数。 */
    public record LlmUserUsage(Long userId, String username, long total) {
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
                            + "AND created_at >= CURDATE() "
                            + "AND created_at < CURDATE() + INTERVAL 1 DAY")) {
                ps.setLong(1, userId);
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

    // ------------------------------------------------------------ F-01 管理员用量页

    /** F-01:按筛选条件计数(分页总数)。 */
    public long countByFilter(LlmLogFilter filter) {
        List<Object> params = new ArrayList<>();
        String where = where(filter, params);
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT COUNT(*) FROM llm_logs l" + where)) {
                bind(ps, params);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    return rs.getLong(1);
                }
            }
        });
    }

    /** F-01:分页明细(时间倒序)。 */
    public List<LlmLog> listPage(LlmLogFilter filter, int offset, int limit) {
        List<Object> params = new ArrayList<>();
        String where = where(filter, params);
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT id, user_id, scene, model, status, prompt_tokens, "
                            + "completion_tokens, duration_ms, error_code, created_at "
                            + "FROM llm_logs l" + where
                            + " ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?")) {
                bind(ps, params);
                ps.setInt(params.size() + 1, Math.max(1, limit));
                ps.setInt(params.size() + 2, Math.max(0, offset));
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

    /** F-01:按日聚合:调用量/成功/降级(本地回退)/失败,近端日期在前。 */
    public List<LlmDailyUsage> dailyUsage(LlmLogFilter filter) {
        List<Object> params = new ArrayList<>();
        String where = where(filter, params);
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT CAST(l.created_at AS DATE) AS day, COUNT(*) AS total, "
                            + "COALESCE(SUM(l.status = 'SUCCESS'), 0) AS success, "
                            + "COALESCE(SUM(l.status = 'FALLBACK'), 0) AS fallback, "
                            + "COALESCE(SUM(l.status = 'FAILED'), 0) AS failed "
                            + "FROM llm_logs l" + where
                            + " GROUP BY day ORDER BY day DESC")) {
                bind(ps, params);
                try (ResultSet rs = ps.executeQuery()) {
                    List<LlmDailyUsage> list = new ArrayList<>();
                    while (rs.next()) {
                        list.add(new LlmDailyUsage(JdbcTimes.getDate(rs, "day"),
                                rs.getLong("total"), rs.getLong("success"),
                                rs.getLong("fallback"), rs.getLong("failed")));
                    }
                    return list;
                }
            }
        });
    }

    /** F-01:按用户聚合:调用次数(调用多的在前;user_id 可空 → 用户名空)。 */
    public List<LlmUserUsage> usageByUser(LlmLogFilter filter) {
        List<Object> params = new ArrayList<>();
        String where = where(filter, params);
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT l.user_id, u.username, COUNT(*) AS total "
                            + "FROM llm_logs l LEFT JOIN users u ON u.id = l.user_id"
                            + where
                            + " GROUP BY l.user_id, u.username ORDER BY total DESC, l.user_id")) {
                bind(ps, params);
                try (ResultSet rs = ps.executeQuery()) {
                    List<LlmUserUsage> list = new ArrayList<>();
                    while (rs.next()) {
                        list.add(new LlmUserUsage(
                                (Long) rs.getObject("user_id", Long.class),
                                rs.getString("username"), rs.getLong("total")));
                    }
                    return list;
                }
            }
        });
    }

    /** 动态筛选:用户/时间范围(排他上界)。 */
    private static String where(LlmLogFilter filter, List<Object> params) {
        StringBuilder sb = new StringBuilder(" WHERE 1=1");
        if (filter.userId() != null) {
            sb.append(" AND l.user_id = ?");
            params.add(filter.userId());
        }
        if (filter.from() != null) {
            sb.append(" AND l.created_at >= ?");
            params.add(filter.from());
        }
        if (filter.toExclusive() != null) {
            sb.append(" AND l.created_at < ?");
            params.add(filter.toExclusive());
        }
        return sb.toString();
    }

    private static void bind(PreparedStatement ps, List<Object> params) throws SQLException {
        for (int i = 0; i < params.size(); i++) {
            ps.setObject(i + 1, params.get(i));
        }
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