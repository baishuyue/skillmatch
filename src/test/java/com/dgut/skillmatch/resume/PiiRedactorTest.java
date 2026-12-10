package com.dgut.skillmatch.resume;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P8-D §2.3 五类脱敏:手机/邮箱/身份证/档案姓名/学号 → 占位标记。
 * 身份证先于手机号替换(18 位串内含 11 位手机形态子串时不受边界误伤)。
 */
class PiiRedactorTest {
    private static final String PHONE = "13912345678";
    private static final String EMAIL = "zhangsan@example.com";
    private static final String ID_CARD = "441323200001011234";
    private static final String NAME = "张三";
    private static final String STUDENT_NO = "202442330101";

    /** 五类脱敏 + 真实样文断言无残留。 */
    @Test
    void redactFiveCategoriesAndNoLeak() {
        String text = "张三,学号 202442330101,手机 13912345678,"
                + "邮箱 zhangsan@example.com,身份证 441323200001011234。";
        String redacted = PiiRedactor.redact(text, NAME, STUDENT_NO);

        assertTrue(redacted.contains("[PHONE]"), "手机号替换为 [PHONE]");
        assertTrue(redacted.contains("[EMAIL]"), "邮箱替换为 [EMAIL]");
        assertTrue(redacted.contains("[ID]"), "身份证替换为 [ID]");
        assertTrue(redacted.contains("[NAME]"), "档案姓名替换为 [NAME]");
        assertTrue(redacted.contains("[STUDENT_NO]"), "学号替换为 [STUDENT_NO]");
        assertFalse(redacted.contains(PHONE), "手机号无残留");
        assertFalse(redacted.contains(EMAIL), "邮箱无残留");
        assertFalse(redacted.contains(ID_CARD), "身份证无残留");
        assertFalse(redacted.contains(NAME), "档案姓名无残留");
        assertFalse(redacted.contains(STUDENT_NO), "学号无残留");
    }

    /** 身份证先于手机号:18 位身份证单独出现时只替换 [ID],不产生 [PHONE]。 */
    @Test
    void idCardBeforePhone() {
        String redacted = PiiRedactor.redact("证件号 441323200001011234 结束", "", "");
        assertTrue(redacted.contains("[ID]"));
        assertFalse(redacted.contains("[PHONE]"), "身份证串不应产生手机占位标记");
        assertFalse(redacted.contains(ID_CARD));
    }

    /** 手机号边界:前后紧邻数字时不替换(避免切走长号段)。 */
    @Test
    void phoneBoundaryDigits() {
        String text = "订单号 21391234567890 与 139123456788 都是普通数字串";
        String redacted = PiiRedactor.redact(text, "", "");
        assertFalse(redacted.contains("[PHONE]"), "数字包夹的 11 位串不是手机号");
        String lone = "联系 13912345678 详见邮件";
        assertTrue(PiiRedactor.redact(lone, "", "").contains("[PHONE]"), "独立手机号要替换");
    }

    /** null/空白姓名与学号不替换(档案字段可能为空)。 */
    @Test
    void nullAndBlankProfileFieldsIgnored() {
        String redacted = PiiRedactor.redact("张三与学号 202442330101", null, "  ");
        assertFalse(redacted.contains("[NAME]"));
        assertFalse(redacted.contains("[STUDENT_NO]"), "空学号不替换");
        assertEquals("张三与学号 202442330101", redacted);
        assertEquals("", PiiRedactor.redact(null, null, null), "null 入参返回空串");
    }

    /** 姓名/学号按字面替换所有出现(含更长词内部,宁可多脱不可漏脱)。 */
    @Test
    void literalReplacementReplacesAllOccurrences() {
        String redacted = PiiRedactor.redact("张三丰与张三", "张三", "");
        assertEquals("[NAME]丰与[NAME]", redacted, "档案姓名按字面全部替换(过脱敏更安全)");
    }
}