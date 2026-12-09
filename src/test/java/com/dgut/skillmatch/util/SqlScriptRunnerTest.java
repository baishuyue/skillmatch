package com.dgut.skillmatch.util;

import com.dgut.skillmatch.DbFixture;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 11.2 SqlScriptRunner 用例。
 * 单元:split 的分号切分、单引号串(含转义与反斜杠)、行注释、块注释、空段过滤;
 * 集成:run / runResource 在 skillmatch_test 库逐条执行并验证落库。
 * (测试类与被测类同包,以访问包私有 split。)
 */
class SqlScriptRunnerTest {

    // ------------------------------------------------------------ split 单元

    @Test
    @DisplayName("split:分号切分多条语句,trim 后输出")
    void splitSplitsOnSemicolon() {
        List<String> stmts = SqlScriptRunner.split(
                "CREATE TABLE a(id INT); INSERT INTO a VALUES (1);");
        assertEquals(2, stmts.size(), "两条语句");
        assertEquals("CREATE TABLE a(id INT)", stmts.get(0), "首段 trim 后");
        assertEquals("INSERT INTO a VALUES (1)", stmts.get(1), "尾段 trim 后");
    }

    @Test
    @DisplayName("split:字符串字面量内的分号不是语句分隔符")
    void splitKeepsSemicolonInsideStringLiteral() {
        List<String> stmts = SqlScriptRunner.split(
                "INSERT INTO t VALUES ('a;b'); SELECT 1");
        assertEquals(2, stmts.size(), "引号内分号不切分,仍是两条语句");
        assertTrue(stmts.get(0).endsWith("('a;b')"), "字符串内容完整保留");
        assertEquals("SELECT 1", stmts.get(1));
    }

    @Test
    @DisplayName("split:两个连续单引号是转义,不终结字符串")
    void splitHandlesEscapedQuote() {
        List<String> stmts = SqlScriptRunner.split(
                "INSERT INTO t VALUES ('it''s ok'); SELECT 1");
        assertEquals(2, stmts.size(), "转义不终止字符串,语句正常切分");
        assertTrue(stmts.get(0).contains("'it''s ok'"), "转义引号原样保留");
    }

    @Test
    @DisplayName("split:字符串内反斜杠转义的下一个字符(含分号)原样进入语句")
    void splitKeepsBackslashEscapeInsideString() {
        List<String> stmts = SqlScriptRunner.split(
                "INSERT INTO t VALUES ('a\\;b'); SELECT 1");
        assertEquals(2, stmts.size(), "反斜杠分号组合不切分语句");
        assertTrue(stmts.get(0).contains("'a\\;b'"), "反斜杠与分号都保留在语句内");
    }

    @Test
    @DisplayName("split:行注释内容跳过,后续语句保留")
    void splitSkipsLineComment() {
        List<String> stmts = SqlScriptRunner.split(
                "-- 表注释\nCREATE TABLE x(id INT);\n-- 尾注释");
        assertEquals(1, stmts.size(), "行注释与尾注释段都不成语句");
        assertEquals("CREATE TABLE x(id INT)", stmts.get(0),
                "换行后语句完整(trim 掉注释换行)");
    }

    @Test
    @DisplayName("split:块注释整段跳过,注释内的分号不切分")
    void splitSkipsBlockComment() {
        List<String> stmts = SqlScriptRunner.split(
                "/* 块注释;分号不算 */ CREATE TABLE y(id INT);");
        assertEquals(1, stmts.size(), "注释内的分号被跳过");
        assertEquals("CREATE TABLE y(id INT)", stmts.get(0), "块注释字符不进入语句");
    }

    @Test
    @DisplayName("split:空白语句段过滤")
    void splitIgnoresBlankSegments() {
        List<String> stmts = SqlScriptRunner.split("  ; ; SELECT 1 ;  ");
        assertEquals(1, stmts.size(), "空白段/空段不产生语句");
        assertEquals("SELECT 1", stmts.get(0));
    }

    // ------------------------------------------------------------ run / runResource 集成

    @Test
    @DisplayName("run:多语句逐条执行(skillmatch_test 库,探针表自清)")
    void runExecutesAllStatementsOnTestDb() {
        DbFixture.ensureReady();
        DbFixture.manager().withConn(conn -> {
            DbFixture.guard(conn);
            dropProbeTable(conn, "sql_probe_inline");
            try {
                SqlScriptRunner.run(conn,
                        "CREATE TABLE sql_probe_inline (id INT PRIMARY KEY,"
                                + " label VARCHAR(50));"
                                + " INSERT INTO sql_probe_inline VALUES (10, '甲'),(20, '乙');");
                try (Statement st = conn.createStatement();
                     ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM sql_probe_inline")) {
                    rs.next();
                    assertEquals(2, rs.getInt(1), "两条 INSERT 均应生效");
                }
            } finally {
                dropProbeTable(conn, "sql_probe_inline");
            }
        });
    }

    @Test
    @DisplayName("runResource:classpath 资源脚本读取并执行")
    void runResourceExecutesClasspathScript() {
        DbFixture.ensureReady();
        DbFixture.manager().withConn(conn -> {
            DbFixture.guard(conn);
            dropProbeTable(conn, "sql_probe_resource");
            try {
                SqlScriptRunner.runResource(conn, "/sql-probe.sql");
                try (Statement st = conn.createStatement();
                     ResultSet rs = st.executeQuery(
                             "SELECT label FROM sql_probe_resource WHERE id = 1")) {
                    rs.next();
                    assertEquals("resource-run", rs.getString(1),
                            "资源脚本应已执行并插入行");
                }
            } finally {
                dropProbeTable(conn, "sql_probe_resource");
            }
        });
    }

    /** 探针表清理:只作用于 skillmatch_test 内本套件自建的表。 */
    private static void dropProbeTable(Connection conn, String table) throws SQLException {
        try (Statement st = conn.createStatement()) {
            st.execute("DROP TABLE IF EXISTS " + table);
        }
    }
}