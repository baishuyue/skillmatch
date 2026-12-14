package com.dgut.skillmatch.database;

import com.dgut.skillmatch.exception.DataAccessException;
import com.dgut.skillmatch.util.SqlScriptRunner;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 客户端启动只支持两条路径:本机演示库自动初始化,受管库只检查不写入。
 * MySQL DDL 会隐式提交,故先检查,再串行执行 DDL,最后单独提交种子事务。
 */
final class SchemaBootstrap {
    private static final Pattern CREATE = Pattern.compile(
            "(?i)^CREATE\\s+TABLE\\s+(?:IF\\s+NOT\\s+EXISTS\\s+)?(\\w+)\\s*\\(");
    private static final Pattern RESET = Pattern.compile("(?i)^DROP TABLE IF EXISTS \\w+$");
    private static final Pattern LOCAL = Pattern.compile(
            "(?i)^jdbc:mysql://(?:127\\.0\\.0\\.1|localhost|\\[::1])(?::\\d+)?/skillmatch(?:_[a-z0-9_]+)?(?:\\?.*)?$");
    private static final String LOCK_NAME = "CONCAT('skillmatch:init:', MD5(DATABASE()))";

    private SchemaBootstrap() {
    }

    static void run(Connection conn, String mode, ConnectionManager.SqlConsumer<Connection> upgrade)
            throws SQLException {
        Map<String, String> schema = definitions();
        if ("managed".equals(mode)) {
            verify(conn, schema.keySet());
            // 启动时拒绝整个混用库，避免只在岗位列表过滤、推荐或历史仍串入演示信息。
            // 只检查来源标记，不改状态、不删除数据，也不把其余岗位认定为已核验。
            try (var check = conn.prepareStatement(
                    "SELECT 1 FROM jobs WHERE CAST(UPPER(TRIM(source)) AS BINARY) = 'SEED' LIMIT 1")) {
                check.setQueryTimeout(5);
                try (var rows = check.executeQuery()) {
                    if (rows.next()) {
                        throw blocked("受管模式检测到演示岗位（SEED），已停止启动。请让管理员改连不含演示数据的独立库。");
                    }
                }
            }
            return;
        }
        if (mode != null && !"demo".equals(mode)) {
            throw blocked("SKILLMATCH_DB_MODE 仅支持 demo 或 managed，请检查配置。");
        }
        if (!LOCAL.matcher(conn.getMetaData().getURL()).matches()) {
            throw blocked("仅本机 skillmatch 系列库可自动初始化。受管库请先迁移并设置 SKILLMATCH_DB_MODE=managed。");
        }
        try (Lock ignored = Lock.acquire(conn)) {
            Set<String> existing = tables(conn);
            if (existing.isEmpty()) {
                try (var st = conn.createStatement()) {
                    for (String ddl : schema.values()) st.executeUpdate(ddl);
                }
            } else {
                if (!existing.containsAll(Set.of("users", "students", "jobs", "skills",
                        "majors", "job_categories", "match_results"))) {
                    throw blocked("数据库已有内容但核心表不完整，已停止初始化。请保留现场并从备份恢复或执行迁移。");
                }
                upgrade.accept(conn);
            }
            verify(conn, schema.keySet());
            if (!hasRows(conn, "users")) {
                // 上次进程若在 DDL 后中断,空表可安全重试;字典与账号只能一起提交。
                boolean fresh = existing.isEmpty() || allEmpty(conn, schema.keySet());
                TransactionManager.onConnection(conn, tx -> {
                    if (fresh) SqlScriptRunner.runResource(tx, "/sql/seed.sql");
                    DataSeeder.seedIfEmpty(tx);
                    return null;
                });
            }
        }
    }

    /** 与管理员监控共用同一份基线，只读取随包脚本，不执行初始化或迁移。 */
    static Set<String> requiredTables() throws SQLException {
        return definitions().keySet();
    }

    /** 只允许静态建表语句,永不执行手工重置脚本中的 DROP。 */
    private static Map<String, String> definitions() throws SQLException {
        var result = new LinkedHashMap<String, String>();
        for (String sql : SqlScriptRunner.readStatements("/sql/schema.sql")) {
            if (RESET.matcher(sql).matches()) continue;
            var match = CREATE.matcher(sql);
            if (!match.find() || result.putIfAbsent(match.group(1), sql) != null) {
                throw blocked("内置建表脚本不符合预期，已停止初始化。");
            }
        }
        if (!result.containsKey("users")) throw blocked("内置建表脚本缺少核心表。");
        return result;
    }

    private static Set<String> tables(Connection conn) throws SQLException {
        Set<String> names = new HashSet<>();
        try (var st = conn.createStatement();
             var rs = st.executeQuery("SELECT table_name FROM information_schema.tables "
                     + "WHERE table_schema = DATABASE()")) {
            while (rs.next()) names.add(rs.getString(1));
        }
        return names;
    }

    private static void verify(Connection conn, Set<String> required) throws SQLException {
        if (!tables(conn).containsAll(required)
                || !SchemaInitializer.columnExists(conn, "match_results", "rank_no")) {
            throw blocked("数据库结构与此版本不一致，请先由管理员执行迁移。");
        }
    }

    private static boolean allEmpty(Connection conn, Set<String> names) throws SQLException {
        for (String name : names) if (hasRows(conn, name)) return false;
        return true;
    }

    // 表名仅来自受限的内置建表语句或常量,不读用户输入。
    private static boolean hasRows(Connection conn, String name) throws SQLException {
        try (var st = conn.createStatement();
             var rs = st.executeQuery("SELECT 1 FROM `" + name + "` LIMIT 1")) {
            return rs.next();
        }
    }

    private static DataAccessException blocked(String reason) {
        return new DataAccessException(reason, null);
    }

    /** 命名锁跨进程有效,不会因 DDL 的隐式提交释放。 */
    private record Lock(Connection conn) implements AutoCloseable {
        static Lock acquire(Connection conn) throws SQLException {
            if (!success(conn, "SELECT GET_LOCK(" + LOCK_NAME + ", 15)")) {
                throw blocked("其他客户端正在初始化此数据库，请稍后重试。");
            }
            return new Lock(conn);
        }

        @Override
        public void close() throws SQLException {
            try {
                if (!success(conn, "SELECT RELEASE_LOCK(" + LOCK_NAME + ")")) {
                    throw new SQLException("数据库初始化锁未正常释放");
                }
            } catch (SQLException failure) {
                // 池化连接不能带着会话锁归还。保留原始异常供排查。
                try {
                    conn.abort(Runnable::run);
                } catch (SQLException abortError) {
                    failure.addSuppressed(abortError);
                }
                throw failure;
            }
        }

        private static boolean success(Connection conn, String sql) throws SQLException {
            try (var st = conn.createStatement(); var rs = st.executeQuery(sql)) {
                return rs.next() && rs.getInt(1) == 1;
            }
        }
    }
}
