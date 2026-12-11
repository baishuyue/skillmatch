package com.dgut.skillmatch.database;

import com.dgut.skillmatch.util.SqlScriptRunner;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

/**
 * 启动时自举建库:库表不存在则执行内置 schema + 种子字典,
 * 并创建演示账号(DataSeeder)。幂等:已建库则跳过。
 */
public final class SchemaInitializer {
    private final ConnectionManager connectionManager;

    public SchemaInitializer(ConnectionManager connectionManager) {
        this.connectionManager = connectionManager;
    }

    public void initialize() {
        connectionManager.withConn(conn -> {
            if (!tableExists(conn, "users")) {
                SqlScriptRunner.runResource(conn, "/sql/schema.sql");
                SqlScriptRunner.runResource(conn, "/sql/seed.sql");
            }
            if (!tableExists(conn, "resume_analyses")) {
                // P8-D 简历诊断:22→23 张表。已建库的老库幂等补建该表,
                // 新库则已由 schema.sql 全量建好,此处直接跳过。
                SqlScriptRunner.runResource(conn, "/sql/resume_analyses.sql");
            }
            if (!tableExists(conn, "job_alerts")) {
                // F-04 岗位订阅提醒:23→24 张表,同样幂等补建。
                SqlScriptRunner.runResource(conn, "/sql/job_alerts.sql");
            }
            if (!columnExists(conn, "match_results", "rank_no")) {
                // P9 rank_no:match_results 的最终展示顺序(1..N,2.1 起 MMR 重排后)。
                // 已建库的老库幂等补列;新库已由 schema.sql 建好直接跳过;
                // 历史行保持 NULL,读取时按 rank_no IS NULL 退回分数排序。
                try (PreparedStatement ps = conn.prepareStatement(
                        "ALTER TABLE match_results ADD COLUMN rank_no INT NULL")) {
                    ps.executeUpdate();
                }
            }
            if (!tableExists(conn, "skill_relations") || !tableExists(conn, "skill_aliases")) {
                // P9 §3.3 技能图谱:24→26 张表。已建库的老库幂等补建 skill_aliases/skill_relations
                // 并灌入种子关系(技能 id 经 skills 字典名字解析,INSERT IGNORE 幂等);
                // 新库已由 schema.sql 建表 + seed.sql 灌种子,此处直接跳过。
                SqlScriptRunner.runResource(conn, "/sql/graph_tables.sql");
            }
            DataSeeder.seedIfEmpty(conn);
        });
    }

    /** 集成测试用:直接对给定连接重建全部表并灌入种子(连接须指向空库)。 */
    public static void rebuild(Connection conn) throws SQLException {
        SqlScriptRunner.runResource(conn, "/sql/schema.sql");
        SqlScriptRunner.runResource(conn, "/sql/seed.sql");
        DataSeeder.seedIfEmpty(conn);
    }

    static boolean tableExists(Connection conn, String table) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT COUNT(*) FROM information_schema.tables "
                        + "WHERE table_schema = DATABASE() AND table_name = ?")) {
            ps.setString(1, table);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() && rs.getLong(1) > 0;
            }
        }
    }

    /** 列存在性(P9:老库幂等补列用,如 match_results.rank_no)。 */
    static boolean columnExists(Connection conn, String table, String column) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT COUNT(*) FROM information_schema.columns "
                        + "WHERE table_schema = DATABASE() AND table_name = ? AND column_name = ?")) {
            ps.setString(1, table);
            ps.setString(2, column);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() && rs.getLong(1) > 0;
            }
        }
    }
}