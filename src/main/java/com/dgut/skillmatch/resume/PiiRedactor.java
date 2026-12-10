package com.dgut.skillmatch.resume;

import java.util.regex.Pattern;

/**
 * PII 脱敏(高级功能设计 §2.3):手机号/邮箱/身份证/学生档案姓名/学号五类,
 * 在简历文本进入解析、打分、落库、大模型(设计预留,默认关闭)之前统一替换。
 *
 * <p>纯函数、无 I/O。替换顺序固定:邮箱 → 身份证 → 学号 → 姓名 → 手机号。
 * 身份证为 18 位数字(含 X/X 尾),其内部往往包含手机号形态子串,
 * 先替换身份证再查手机号;学号先于手机号,避免独立出现的学号数字串
 * 中混入手机号形态时被先截断。手机号规则 {@code 1[3-9]\d{9}} 附加
 * 「前后不能是数字」边界,避免命中更长的编号/证件号片段(口径不变,
 * 边界化处理是同一规则的精确化)。替换结果只保留占位标记,
 * 原文不落库(仅保存哈希 + 脱敏文本,见 resume_analyses 表)。
 */
public final class PiiRedactor {
    /** 邮箱(§2.3 规则)。 */
    private static final Pattern EMAIL =
            Pattern.compile("[\\w.+-]+@[\\w-]+\\.[\\w.]+");
    /** 身份证:17 位数字 + 数字或 X/x。 */
    private static final Pattern ID_CARD =
            Pattern.compile("\\d{17}[\\dXx]");
    /** 手机号:11 位,首位 1、第二位 3-9,前后均不能是数字。 */
    private static final Pattern PHONE =
            Pattern.compile("(?<!\\d)1[3-9]\\d{9}(?!\\d)");

    private PiiRedactor() {
    }

    /**
     * 五类脱敏:手机 → [PHONE]、邮箱 → [EMAIL]、身份证 → [ID]、
     * 档案姓名 → [NAME]、学号 → [STUDENT_NO]。
     * 姓名与学号来自当前登录学生的档案(students.name / students.student_no),
     * 为空时不做对应替换。
     */
    public static String redact(String text, String studentName, String studentNo) {
        String s = text == null ? "" : text;
        s = EMAIL.matcher(s).replaceAll("[EMAIL]");
        s = ID_CARD.matcher(s).replaceAll("[ID]");
        s = replaceLiteral(s, studentNo, "[STUDENT_NO]");
        s = replaceLiteral(s, studentName, "[NAME]");
        s = PHONE.matcher(s).replaceAll("[PHONE]");
        return s;
    }

    /** 档案字面量(学号/姓名):非空才整词替换,不做词法边界(过长匹配宁可多脱)。 */
    private static String replaceLiteral(String text, String literal, String mark) {
        if (literal == null || literal.isBlank()) {
            return text;
        }
        return Pattern.compile(Pattern.quote(literal.trim())).matcher(text).replaceAll(mark);
    }
}