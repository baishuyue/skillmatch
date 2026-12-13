package com.dgut.skillmatch.util;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

/**
 * SQL 脚本执行器:按语句切分后逐条执行。
 * 正确处理:单引号字符串(含 '' 转义与反斜杠转义)、-- 行注释、块注释,
 * 因此字符串字面量中的分号不会被误当语句分隔符。
 * 只用于执行仓库内置的 schema/seed 脚本,不执行任何拼接 SQL。
 */
public final class SqlScriptRunner {
    private SqlScriptRunner() {
    }

    /** 从 classpath 读取脚本并执行。 */
    public static void runResource(Connection conn, String resourcePath) throws SQLException {
        execute(conn, readStatements(resourcePath));
    }

    /** 加载已分句的内置 SQL,允许调用方在执行 DDL 前完成校验。 */
    public static List<String> readStatements(String resourcePath) throws SQLException {
        try (InputStream in = SqlScriptRunner.class.getResourceAsStream(resourcePath)) {
            if (in == null) {
                throw new IOException("找不到内置脚本: " + resourcePath);
            }
            String sql = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            return split(sql);
        } catch (IOException e) {
            throw new SQLException("读取内置脚本失败: " + resourcePath, e);
        }
    }

    /** 切分并执行脚本(每条独立执行,不启用 multi-queries)。 */
    public static void run(Connection conn, String script) throws SQLException {
        execute(conn, split(script));
    }

    private static void execute(Connection conn, List<String> statements) throws SQLException {
        for (String stmt : statements) {
            try (Statement st = conn.createStatement()) {
                st.execute(stmt);
            }
        }
    }

    static List<String> split(String script) {
        List<String> statements = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        int i = 0;
        int n = script.length();
        boolean inSingleQuote = false;
        boolean inLineComment = false;
        boolean inBlockComment = false;
        while (i < n) {
            char c = script.charAt(i);
            char next = i + 1 < n ? script.charAt(i + 1) : '\0';

            if (inLineComment) {
                if (c == '\n') {
                    inLineComment = false;
                    current.append(c);
                }
                i++;
                continue;
            }
            if (inBlockComment) {
                if (c == '*' && next == '/') {
                    inBlockComment = false;
                    i += 2;
                    continue;
                }
                i++;
                continue;
            }
            if (!inSingleQuote && c == '-' && next == '-') {
                inLineComment = true;
                i += 2;
                continue;
            }
            if (!inSingleQuote && c == '/' && next == '*') {
                inBlockComment = true;
                i += 2;
                continue;
            }
            if (inSingleQuote) {
                if (c == '\\') {
                    current.append(c).append(next);
                    i += 2;
                    continue;
                }
                if (c == '\'') {
                    if (next == '\'') {          // '' 转义
                        current.append("''");
                        i += 2;
                        continue;
                    }
                    inSingleQuote = false;
                }
                current.append(c);
                i++;
                continue;
            }
            // 引号外
            if (c == '\'') {
                inSingleQuote = true;
                current.append(c);
                i++;
                continue;
            }
            if (c == ';') {
                addIfNotBlank(statements, current);
                current.setLength(0);
                i++;
                continue;
            }
            current.append(c);
            i++;
        }
        addIfNotBlank(statements, current);
        return statements;
    }

    private static void addIfNotBlank(List<String> out, StringBuilder sb) {
        String s = sb.toString().trim();
        if (!s.isEmpty()) {
            out.add(s);
        }
    }
}