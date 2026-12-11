package com.dgut.skillmatch.util;

import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * CSV 导出工具(F-06):UTF-8 带 BOM(Excel 双击直开不乱码)+ 公式注入防护
 * (以 = + - @ 制表符 回车开头的单元格前置单引号,OWASP CSV Injection 口径)
 * + RFC 4180 转义(含引号/逗号/换行的单元格用双引号包裹,内部双引号转成两个)。
 *
 * <p>导出的列内容由调用方决定:只导业务展示字段,不含口令哈希/API Key/
 * prompt/响应原文等敏感字段(红线见 final-optimization-plan §5.6)。
 */
public final class CsvExporter {

    /** UTF-8 BOM:Excel 打开 CSV 的编码识别标记(EF BB BF)。 */
    public static final String BOM = "﻿";
    /** 行分隔符(RFC 4180:CRLF)。 */
    private static final String ROW_SEPARATOR = "\r\n";
    /** 公式注入防护前缀(单引号;Excel/Sheets 将其后内容按文本处理)。 */
    private static final String INJECTION_PREFIX = "'";

    private CsvExporter() {
    }

    /** 整表导出:首行表头 + 数据行,带 BOM、CRLF 行分隔、末尾 CRLF。 */
    public static String export(List<String> headers, List<List<String>> rows) {
        StringBuilder sb = new StringBuilder();
        sb.append(BOM);
        appendRow(sb, headers);
        for (List<String> row : rows) {
            appendRow(sb, row);
        }
        return sb.toString();
    }

    /** UTF-8(含 BOM)字节序列,直接写文件。 */
    public static byte[] exportBytes(List<String> headers, List<List<String>> rows) {
        return export(headers, rows).getBytes(StandardCharsets.UTF_8);
    }

    private static void appendRow(StringBuilder sb, List<String> cells) {
        for (int i = 0; i < cells.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(escape(cells.get(i)));
        }
        sb.append(ROW_SEPARATOR);
    }

    /**
     * 单元格 → CSV 文本:先做公式注入防护,再按需 RFC 4180 包裹。
     * 防护必须先于包裹——若先包裹,以 = 开头的单元格会被引号还原成公式。
     */
    static String escape(String cell) {
        if (cell == null) {
            return "";
        }
        String guarded = guardInjection(cell);
        if (needsQuoting(guarded)) {
            return quote(guarded);
        }
        return guarded;
    }

    /** 公式注入防护:以 = + - @ 制表符(Tab)回车(CR)开头的单元格前置单引号。 */
    private static String guardInjection(String cell) {
        if (cell.isEmpty()) {
            return cell;
        }
        char first = cell.charAt(0);
        if (first == '=' || first == '+' || first == '-' || first == '@'
                || first == '\t' || first == '\r') {
            return INJECTION_PREFIX + cell;
        }
        return cell;
    }

    /** 含逗号/双引号/换行(LF)/回车(CR)的单元格须双引号包裹(RFC 4180)。 */
    private static boolean needsQuoting(String cell) {
        for (int i = 0; i < cell.length(); i++) {
            char c = cell.charAt(i);
            if (c == ',' || c == '"' || c == '\n' || c == '\r') {
                return true;
            }
        }
        return false;
    }

    /** 双引号包裹,内部双引号转成两个(转义顺序在防护之后)。 */
    private static String quote(String cell) {
        return '"' + cell.replace("\"", "\"\"") + '"';
    }
}