package com.dgut.skillmatch.database;

import com.dgut.skillmatch.util.JdbcTimes;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/** 只读巡检：固定投影，不加载账号明细、业务文本、凭据或非应用表名。 */
public final class DatabaseInspector {
    private static final Pattern VERSION = Pattern.compile("^([0-9]{1,3}\\.[0-9]{1,3}\\.[0-9]{1,4})(?:$|[-+ ])");
    private final ConnectionManager db;

    public DatabaseInspector(ConnectionManager db) {
        this.db = db;
    }

    public enum Mode { DEMO, MANAGED, UNKNOWN }

    public record Summary(long accounts, long publishedJobs, long activeSkills, LocalDateTime lastJobUpdate) {}

    public record Snapshot(String version, Mode mode, boolean serverReadOnly, LocalDateTime checkedAt,
                           List<String> requiredTables, List<String> missingTables, boolean rankColumn,
                           Optional<Summary> summary) {
        public Snapshot {
            requiredTables = List.copyOf(requiredTables);
            missingTables = List.copyOf(missingTables);
        }

        /** 与客户端启动条件对齐，不声称做了全量列/索引校验或版本化迁移。 */
        public boolean baselinePresent() {
            return missingTables.isEmpty() && rankColumn;
        }
    }

    /** 同一个自动提交连接在读取前后核对真实身份。检查结束时权限有变则丢弃整次结果。 */
    public Optional<Snapshot> inspect(long userId, String username) throws SQLException {
        try (Connection connection = db.getConnection()) {
            // Hikari 归还连接时恢复这两项。限制单次查询，也限制网络无响应时的等待。
            connection.setNetworkTimeout(Runnable::run, 5_000);
            connection.setReadOnly(true);
            if (!activeAdmin(connection, userId, username)) return Optional.empty();

            Set<String> required = SchemaBootstrap.requiredTables();
            Set<String> present = new HashSet<>();
            boolean rank = false;
            String slots = String.join(",", Collections.nCopies(required.size(), "?"));
            try (var query = prepare(connection, """
                    SELECT t.table_name, c.column_name IS NOT NULL
                    FROM information_schema.tables t
                    LEFT JOIN information_schema.columns c ON c.table_schema = t.table_schema
                        AND c.table_name = t.table_name AND c.table_name = 'match_results'
                        AND c.column_name = 'rank_no'
                    WHERE t.table_schema = DATABASE() AND t.table_type = 'BASE TABLE'
                        AND t.table_name IN (%s)
                    """.formatted(slots))) {
                int index = 1;
                for (String name : required) query.setString(index++, name);
                try (var rows = query.executeQuery()) {
                    while (rows.next()) {
                        String name = rows.getString(1);
                        if (required.contains(name)) present.add(name);
                        if ("match_results".equals(name)) rank = rows.getBoolean(2);
                    }
                }
            }
            List<String> missing = required.stream().filter(name -> !present.contains(name)).toList();
            Optional<Summary> summary = present.containsAll(Set.of("users", "jobs", "skills"))
                    ? readSummary(connection) : Optional.empty();
            Snapshot snapshot;
            try (var query = prepare(connection,
                    "SELECT VERSION(), @@global.read_only, CURRENT_TIMESTAMP AS checked_at");
                 var row = query.executeQuery()) {
                if (!row.next()) throw new SQLException();
                var version = VERSION.matcher(row.getString(1));
                snapshot = new Snapshot(version.find() ? version.group(1) : "版本未知", mode(),
                        row.getBoolean(2), JdbcTimes.getDateTime(row, "checked_at"),
                        List.copyOf(required), missing, rank, summary);
            }
            return activeAdmin(connection, userId, username) ? Optional.of(snapshot) : Optional.empty();
        }
    }

    private static boolean activeAdmin(Connection connection, long id, String username) throws SQLException {
        try (var query = prepare(connection, """
                SELECT 1 FROM users
                WHERE id = ? AND CAST(username AS BINARY) = CAST(? AS BINARY)
                    AND role = 'ADMIN' AND status = 'ACTIVE'
                """)) {
            query.setLong(1, id);
            query.setString(2, username);
            try (var row = query.executeQuery()) {
                return row.next();
            }
        }
    }

    private static Optional<Summary> readSummary(Connection connection) throws SQLException {
        try (var query = prepare(connection, """
                SELECT (SELECT COUNT(*) FROM users), COUNT(*),
                       (SELECT COUNT(*) FROM skills WHERE status = 'ACTIVE'),
                       MAX(updated_at) AS last_job_update
                FROM jobs WHERE status = 'PUBLISHED'
                """); var row = query.executeQuery()) {
            if (!row.next()) return Optional.empty();
            return Optional.of(new Summary(row.getLong(1), row.getLong(2), row.getLong(3),
                    JdbcTimes.getDateTime(row, "last_job_update")));
        } catch (SQLException e) {
            // 部分授权或字段未升级：连接仍有效时允许检查结构，不用 0 代替未知。
            if ("42S22".equals(e.getSQLState()) || "42S02".equals(e.getSQLState())
                    || e.getErrorCode() == 1142 || e.getErrorCode() == 1143) return Optional.empty();
            throw e;
        }
    }

    private static PreparedStatement prepare(Connection connection, String sql) throws SQLException {
        PreparedStatement query = connection.prepareStatement(sql);
        query.setQueryTimeout(3);
        return query;
    }

    private static Mode mode() {
        return switch (System.getenv().getOrDefault("SKILLMATCH_DB_MODE", "demo")) {
            case "demo" -> Mode.DEMO;
            case "managed" -> Mode.MANAGED;
            default -> Mode.UNKNOWN;
        };
    }
}
