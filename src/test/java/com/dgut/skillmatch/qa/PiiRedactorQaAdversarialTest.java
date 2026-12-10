package com.dgut.skillmatch.qa;

import com.dgut.skillmatch.resume.PiiRedactor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P8-D QA 对抗验收(§2.3 PII 脱敏):变形样文攻击。
 * 开发自测用规整样文(纯连续 11 位手机/常见邮箱);本类用变形样本独立验证:
 *
 * <p>风险登记(QA 对抗发现,课程 Demo 可接受但须知情):
 * <ul>
 * <li>带分隔符手机号(138-1234-5678 / 138 1234 5678)与 +86 国码前缀
 *     不在脱敏范围——§2.3 规则 1[3-9]\d{9} 只认纯连续 11 位,
 *     本测试锁定该口径(数字包夹边界是防误伤设计);</li>
 * <li>unicode 域名邮箱(\w 不含非 ASCII)不在脱敏范围,同样锁定口径。</li>
 * </ul>
 */
class PiiRedactorQaAdversarialTest {

    private static final String NAME = "张三";
    private static final String STUDENT_NO = "202442330101";

    // ------------------------------------------------------------- A 变形手机

    @Test
    @DisplayName("变形手机:连字符/空格分隔与 +86 国码按口径不脱敏;纯连续 11 位阳性对照脱敏")
    void malformedPhoneSeparatorsAreOutsideSpec() {
        // 阳性对照:纯连续 11 位必须脱敏。
        assertTrue(PiiRedactor.redact("联系 13812345678 确认", "", "")
                        .contains("[PHONE]"), "纯连续 11 位手机号必须替换为 [PHONE]");

        // 带分隔符:规则 1[3-9]\d{9} 只匹配连续数字,138-1234-5678 中
        // 无连续 11 位段(138 / 1234 / 5678 三段),不产生 [PHONE](口径外)。
        String dashed = PiiRedactor.redact("电话 138-1234-5678 请回电", "", "");
        assertFalse(dashed.contains("[PHONE]"), "连字符手机号按口径不脱敏(登记风险)");
        assertEquals("电话 138-1234-5678 请回电", dashed, "分隔符手机号原文保留(口径内)");

        String spaced = PiiRedactor.redact("电话 138 1234 5678 请回电", "", "");
        assertFalse(spaced.contains("[PHONE]"), "空格手机号按口径不脱敏(登记风险)");

        // +86 国码:13812345678 的前一个字符是数字 6,(?<!\d) 边界拒绝,
        // 防止长号段误切(与开发自测口径一致),原串保留。
        String country = PiiRedactor.redact("电话 +86138123456 78 请回电", "", "");
        assertFalse(country.contains("[PHONE]"), "国码前缀手机号按口径不脱敏(边界防误切)");

        // 但独立出现的 13812345678(前后非数字)即使紧跟分隔符之外仍脱敏。
        String isolated = PiiRedactor.redact("手机+86 13812345678 速联", "", "");
        assertTrue(isolated.contains("[PHONE]"), "空格后的连续 11 位数字仍要脱敏");
    }

    @Test
    @DisplayName("长数字串中的 11 位子串不误伤(边界);独立手机段在长串内不被切走")
    void elevenDigitSubstringInsideLongerRun() {
        // 12 位订单号 913812345678:13812345678 前邻数字 → 不匹配(防误伤)。
        String twelve = PiiRedactor.redact("订单 913812345678 已发货", "", "");
        assertFalse(twelve.contains("[PHONE]"), "前邻数字的 11 位子串不是手机号");
        assertTrue(twelve.contains("913812345678"), "订单号完整保留");

        // 后邻数字同样不切走。
        String trailing = PiiRedactor.redact("单号 138123456789 请查收", "", "");
        assertFalse(trailing.contains("[PHONE]"), "后邻数字的 11 位子串不是手机号");
        assertFalse(trailing.contains("13812345678 "), "整段不切走");
    }

    // ------------------------------------------------------------- A 变形邮箱

    @Test
    @DisplayName("变形邮箱:plus 标签/多级域名/大写可命中;unicode 域名按口径不命中(登记)")
    void emailVariants() {
        // plus 标签 + 多级域名:zhangsan+dgut@mail.example.com.cn。
        String plus = PiiRedactor.redact("邮箱 zhangsan+dgut@mail.example.com.cn 谢谢", "", "");
        assertTrue(plus.contains("[EMAIL]"), "plus 标签+多级域名邮箱要脱敏");
        assertFalse(plus.contains("zhangsan+dgut@mail.example.com.cn"), "邮箱无残留");

        // 大写字母与单词边界域名:NAME@GMail.COM.cn。
        String upper = PiiRedactor.redact("邮箱 Zhang.San99@GMail.COM 谢谢", "", "");
        assertTrue(upper.contains("[EMAIL]"), "大写邮箱要脱敏(\\w 含 A-Z)");
        assertFalse(upper.contains("Zhang.San99@GMail.COM"), "大写邮箱无残留");

        // unicode 域名:\w 默认不匹配非 ASCII,口径外(登记风险)。
        String unicode = PiiRedactor.redact("邮箱 zhangsan@例え.jp 谢谢", "", "");
        assertFalse(unicode.contains("[EMAIL]"), "unicode 域名邮箱按口径不脱敏(登记)");
    }

    // ------------------------------------------------------------- A 身份证变形

    @Test
    @DisplayName("身份证 x/X 尾命中;长数字串中 18 位被前缀式吞吃(宁可多脱),无手机泄漏")
    void idCardTailsAndLongDigitRuns() {
        String lowerX = PiiRedactor.redact("证件 44132320000101123x 尾", "", "");
        assertTrue(lowerX.contains("[ID]"), "小写 x 尾 18 位证件号要脱敏");
        assertFalse(lowerX.contains("44132320000101123x"), "小写 x 尾证件号无残留");

        String upperX = PiiRedactor.redact("证件 44132320000101123X 尾", "", "");
        assertTrue(upperX.contains("[ID]"), "大写 X 尾 18 位证件号要脱敏");

        // 25 位数字串:身份证正则无前后边界,前 18 位被替换(宁可多脱),
        // 剩余 7 位无法构成手机形态(11 位),不产生泄漏或嵌套错乱。
        String longRun = PiiRedactor.redact("编号 4413232000010112341234567 备案", "", "");
        assertTrue(longRun.contains("[ID]"), "长数字串前 18 位按身份证吞吃(宁可多脱)");
        assertFalse(longRun.contains("441323200001011234"), "18 位前缀无残留");
        assertFalse(longRun.contains("[PHONE]"), "尾段不产生手机占位嵌套");
    }

    // ------------------------------------------------------------- A 顺序攻击

    @Test
    @DisplayName("顺序攻击:五类 PII 同段混排全部正确脱敏,无嵌套错乱、无原文残留")
    void redactionOrderAttackAllFivePiiMixed() {
        // 邮箱内嵌手机形态 / 身份证内嵌手机形态 / 独立手机 / 学号 / 姓名。
        String text = "张三,学号 202442330101,手机 13812345678,"
                + "邮箱 13812345678@163.com,身份证 441323200001011234,"
                + "备用 13912345678,联系 1381234 5678 转 8002。";
        String redacted = PiiRedactor.redact(text, NAME, STUDENT_NO);

        assertTrue(redacted.contains("[EMAIL]"), "邮箱整体先替换(含手机形态的邮箱地址)");
        assertFalse(redacted.contains("13812345678@163.com"), "邮箱无残留");
        assertFalse(redacted.contains("@163"), "邮箱域无残留");
        assertTrue(redacted.contains("[ID]"), "身份证替换为 [ID]");
        assertFalse(redacted.contains("441323200001011234"), "身份证无残留");
        assertTrue(redacted.contains("[STUDENT_NO]"), "学号替换");
        assertTrue(redacted.contains("[NAME]"), "档案姓名替换");
        assertFalse(redacted.contains("张三"), "姓名无残留");
        // 独立手机号替换;邮箱/身份证已先一步整体替换,不会把它们的占位
        // 标记里的内容再切成 [PHONE](占位标记无数字,不会二次命中)。
        assertFalse(redacted.contains("13812345678"), "全部手机形态无残留");
        assertFalse(redacted.contains("13912345678"), "备用手机无残留");
        // 无嵌套错乱:不存在 [EMAIL] 被二次替换出的 [PHONE] 之类畸形组合。
        assertFalse(redacted.contains("PHONE]@"), "无占位标记内嵌套");
        assertFalse(redacted.contains("[PHONE]]"), "无重叠占位");
    }

    // ------------------------------------------------------------- A 姓名/学号口径

    @Test
    @DisplayName("姓名上下文一致替换;他人姓名不替换;学号短子串不替换(字面量全串口径)")
    void nameContextsAndOtherNames() {
        // 档案姓名在不同上下文(句首/句尾/带称谓)一致替换。
        String mixed = "张三同学于 2024 年入学。老师点名张三。大家叫张三丰。";
        String redacted = PiiRedactor.redact(mixed, NAME, "");
        assertFalse(redacted.contains("张三同学"), "句中档案姓名带称谓要替换");
        assertFalse(redacted.contains("老师点名张三"), "句尾档案姓名要替换");
        assertTrue(redacted.contains("[NAME]同学"), "称谓前后占位一致");
        assertTrue(redacted.contains("[NAME]丰"), "更长词内部按字面整段替换(宁多脱)");

        // 他人姓名(非档案姓名)不替换——只脱当前用户档案姓名的口径。
        String others = "李四与王五约张三自习。";
        String redacted2 = PiiRedactor.redact(others, NAME, "");
        assertTrue(redacted2.contains("李四"), "他人姓名李四保留(口径:只脱档案姓名)");
        assertTrue(redacted2.contains("王五"), "他人姓名王五保留");
        assertFalse(redacted2.contains("张三"), "档案姓名张三替换");

        // 学号短子串(11 位,差末位)不替换:字面量按全串匹配。
        String substring = "短号 20244233010 与全号 202442330101。";
        String redacted3 = PiiRedactor.redact(substring, "", STUDENT_NO);
        assertTrue(redacted3.contains("20244233010 "), "学号短子串保留(非完整字面量)");
        assertFalse(redacted3.contains("202442330101"), "完整学号替换");
        assertTrue(redacted3.contains("[STUDENT_NO]"), "学号占位出现");
    }

    @Test
    @DisplayName("姓名替换不产占位递归:[NAME] 文本再脱敏不二次变形")
    void nameReplacementIsIdempotent() {
        String once = PiiRedactor.redact("张三的电话 13812345678", NAME, "");
        String twice = PiiRedactor.redact(once, NAME, "");
        assertEquals(once, twice, "已脱敏文本再跑一遍不变形(占位无数字/档案字面量)");
        assertTrue(once.contains("[NAME]") && once.contains("[PHONE]"), "姓名与手机都替换");
    }
}