package com.dgut.skillmatch.util;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * CSV 导出工具单元测试(F-06,final-optimization-plan §5.6):
 * UTF-8 BOM(Excel 直开)、公式注入防护(= + - @ Tab CR 开头前置单引号)、
 * RFC 4180 转义(逗号/双引号/换行)、防护与转义叠加的顺序。
 */
class CsvExporterTest {

    @Test
    @DisplayName("BOM + CRLF 行分隔 + 尾随 CRLF:export 整表结构")
    void bomAndRowStructure() {
        String csv = CsvExporter.export(
                List.of("岗位", "用人单位", "城市"),
                List.of(
                        List.of("Java 后端开发实习生", "星图科技", "东莞"),
                        List.of("前端开发实习生", "云桥软件", "深圳")));
        assertTrue(csv.startsWith("﻿"), "首字符是 UTF-8 BOM");
        assertEquals("﻿岗位,用人单位,城市\r\n"
                        + "Java 后端开发实习生,星图科技,东莞\r\n"
                        + "前端开发实习生,云桥软件,深圳\r\n",
                csv, "BOM + 表头 + 数据行,CRLF 分隔与收尾");
    }

    @Test
    @DisplayName("BOM 字节序列 EF BB BF(exportBytes 供写文件)")
    void bomUtf8Bytes() {
        byte[] bytes = CsvExporter.exportBytes(List.of("A"), List.of(List.of("中文")));
        assertArrayEquals(new byte[]{
                        (byte) 0xEF, (byte) 0xBB, (byte) 0xBF, 'A', '\r', '\n',
                        (byte) 0xE4, (byte) 0xB8, (byte) 0xAD, (byte) 0xE6, (byte) 0x96, (byte) 0x87,
                        '\r', '\n'},
                bytes, "前 3 字节固定 EF BB BF(BOM),正文 UTF-8(中文 3 字节/字),CRLF 分隔与收尾");
        assertTrue(new String(bytes, java.nio.charset.StandardCharsets.UTF_8)
                .endsWith("A\r\n中文\r\n"), "UTF-8 编码正文");
    }

    @Test
    @DisplayName("公式注入防护:= + - @ Tab CR 开头的单元格前置单引号")
    void injectionGuardForLeadingDangerChars() {
        assertEquals("'=1+1", CsvExporter.escape("=1+1"));
        assertEquals("'+SUM(A1)", CsvExporter.escape("+SUM(A1)"));
        assertEquals("'-2-3", CsvExporter.escape("-2-3"));
        assertEquals("'@cmd", CsvExporter.escape("@cmd"));
        assertEquals("'\tx", CsvExporter.escape("\tx"));
        // CR 开头的单元格:防护加 ' 后 CR 仍在内容里,RFC 4180 要求含 CR 的字段整体包裹。
        assertEquals("\"'\rx\"", CsvExporter.escape("\rx"));
        assertEquals("普通文本不防护", CsvExporter.escape("普通文本不防护"));
        assertEquals("5-3 不防护", CsvExporter.escape("5-3 不防护"),
                "- 不在开头不防护,含逗号才包裹");
        assertEquals("", CsvExporter.escape(null), "null 单元格导出为空串");
    }

    @Test
    @DisplayName("RFC 4180 转义:逗号/双引号/换行触发包裹,双引号转成两个")
    void escapingQuotesCommasNewlines() {
        assertEquals("\"a,b\"", CsvExporter.escape("a,b"));
        assertEquals("\"多,个,逗号\"", CsvExporter.escape("多,个,逗号"));
        assertEquals("\"他说\"\"你好\"\"\"", CsvExporter.escape("他说\"你好\""),
                "内部双引号转成两个");
        assertEquals("\"第一行\n第二行\"", CsvExporter.escape("第一行\n第二行"),
                "LF 保留在包裹内");
        assertEquals("\"a\r\nb\"", CsvExporter.escape("a\r\nb"), "CR LF 保留在包裹内");
    }

    @Test
    @DisplayName("防护先于包裹:= 开头且含逗号 → 先加 ' 再整体双引号包裹")
    void guardBeforeQuoting() {
        assertEquals("\"'=1,2\"", CsvExporter.escape("=1,2"),
                "若先包裹,Excel 会把引号内容还原成公式——防护必须在前");
    }
}