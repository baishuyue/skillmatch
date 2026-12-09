package com.dgut.skillmatch.llm;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 11.2 AiAdviceValidator 用例(单元,无 DB、无网)。
 * 覆盖:合法输出通过 / 空 / Markdown 代码块 / 非 JSON / 字段不齐或多余 /
 * 类型错 / 条数上限(5) / 单项长度上限(100/150) / summary 与 disclaimer 上限 /
 * 禁用词 / 个人敏感信息回流。测试类与被测类同包(validate 为包私有)。
 */
class AiAdviceValidatorTest {

    /** 合法样例:7 个键不多不少,各字段类型与长度均达标。 */
    private static final String VALID_JSON = """
            {
              "summary": "画像与目标岗位匹配度中等,建议优先补齐中间件知识。",
              "strengths": ["Java 基础扎实", "有完整的后端项目经历"],
              "gaps": ["缓存与消息中间件实践不足"],
              "learningPlan": ["第 1-2 周:MySQL 进阶", "第 3-4 周:Redis 与消息队列入门"],
              "interviewQuestions": ["讲一讲数据库索引的原理"],
              "resumeTips": ["项目描述补充量化结果"],
              "disclaimer": "以上建议仅供参考,不构成录用承诺。"
            }
            """;

    // ------------------------------------------------------------ 合法通过

    @Test
    @DisplayName("合法输出:字段完整 → 通过,且 fallback=false")
    void validAdvicePasses() {
        LlmAdvice advice = AiAdviceValidator.validate(VALID_JSON, List.of());
        assertEquals("画像与目标岗位匹配度中等,建议优先补齐中间件知识。", advice.summary());
        assertEquals(2, advice.strengths().size());
        assertEquals(1, advice.gaps().size());
        assertEquals("以上建议仅供参考,不构成录用承诺。", advice.disclaimer());
        assertFalse(advice.fallback(), "真实模型输出不是回退内容");
        assertNull(advice.fallbackCode(), "非回退时无降级码");
    }

    // ------------------------------------------------------------ 输入形态拒绝

    @Test
    @DisplayName("null / 空串 / 纯空白 → 拒绝")
    void nullOrBlankRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> AiAdviceValidator.validate(null, List.of()), "null 输入");
        assertThrows(IllegalArgumentException.class,
                () -> AiAdviceValidator.validate("", List.of()), "空串输入");
        assertThrows(IllegalArgumentException.class,
                () -> AiAdviceValidator.validate("   ", List.of()), "纯空白输入");
    }

    @Test
    @DisplayName("Markdown 代码块包裹 → 拒绝")
    void markdownCodeBlockRejected() {
        String wrapped = "```json\n" + VALID_JSON + "\n```";
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> AiAdviceValidator.validate(wrapped, List.of()));
        assertTrue(ex.getMessage().contains("Markdown"), "指明代码块问题: " + ex.getMessage());
    }

    @Test
    @DisplayName("非 JSON 文本 → 拒绝")
    void nonJsonObjectRejected() {
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> AiAdviceValidator.validate("这不是一段 JSON 文本", List.of()));
        assertTrue(ex.getMessage().contains("JSON"), "指明不是合法 JSON: " + ex.getMessage());
    }

    // ------------------------------------------------------------ 字段集校验

    @Test
    @DisplayName("字段缺失或多出一个 → 拒绝(键集必须恰好 7 个)")
    void missingOrExtraFieldRejected() {
        String missing = "{ \"summary\": \"概要\", \"strengths\": [\"a\"], \"gaps\": [\"b\"],"
                + " \"learningPlan\": [\"c\"], \"interviewQuestions\": [\"d\"],"
                + " \"resumeTips\": [\"e\"] }";
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> AiAdviceValidator.validate(missing, List.of()), "缺 disclaimer");
        assertTrue(ex.getMessage().contains("字段"), "指明字段集问题: " + ex.getMessage());
        String extra = VALID_JSON.replace("\"disclaimer\":",
                "\"extraField\": \"多余键值\", \"disclaimer\":");
        assertThrows(IllegalArgumentException.class,
                () -> AiAdviceValidator.validate(extra, List.of()), "8 个键(多一个)");
    }

    @Test
    @DisplayName("字段类型错:strengths 不是数组 / summary 不是字符串 → 拒绝")
    void wrongTypeRejected() {
        String strengthsNotArray = "{ \"summary\": \"s\", \"strengths\": \"不是数组\","
                + " \"gaps\": [], \"learningPlan\": [], \"interviewQuestions\": [],"
                + " \"resumeTips\": [], \"disclaimer\": \"d\" }";
        IllegalArgumentException ex1 = assertThrows(IllegalArgumentException.class,
                () -> AiAdviceValidator.validate(strengthsNotArray, List.of()));
        assertTrue(ex1.getMessage().contains("数组"), "指明应为数组: " + ex1.getMessage());
        String summaryNotString = "{ \"summary\": 123, \"strengths\": [], \"gaps\": [],"
                + " \"learningPlan\": [], \"interviewQuestions\": [],"
                + " \"resumeTips\": [], \"disclaimer\": \"d\" }";
        IllegalArgumentException ex2 = assertThrows(IllegalArgumentException.class,
                () -> AiAdviceValidator.validate(summaryNotString, List.of()));
        assertTrue(ex2.getMessage().contains("字符串"), "指明应为字符串: " + ex2.getMessage());
    }

    // ------------------------------------------------------------ 数量与长度边界

    @Test
    @DisplayName("数组条数:6 条拒 / 恰 5 条过")
    void arraySizeBoundary() {
        String sixItems = jsonWithStrengths("1", "2", "3", "4", "5", "6");
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> AiAdviceValidator.validate(sixItems, List.of()));
        assertTrue(ex.getMessage().contains("条"), "指明条数上限: " + ex.getMessage());
        String fiveItems = jsonWithStrengths("一", "二", "三", "四", "五");
        LlmAdvice advice = AiAdviceValidator.validate(fiveItems, List.of());
        assertEquals(5, advice.strengths().size(), "5 条恰好在边界内通过");
    }

    @Test
    @DisplayName("单项长度:strengths 101 字拒 / 100 字过;learningPlan 151 拒 / 150 过")
    void itemLengthBoundary() {
        IllegalArgumentException exStrength = assertThrows(IllegalArgumentException.class,
                () -> AiAdviceValidator.validate(jsonWithStrengths("x".repeat(101)), List.of()));
        assertTrue(exStrength.getMessage().contains("100"),
                "strengths/gaps 单项上限 100: " + exStrength.getMessage());
        AiAdviceValidator.validate(jsonWithStrengths("x".repeat(100)), List.of());
        IllegalArgumentException exPlan = assertThrows(IllegalArgumentException.class,
                () -> AiAdviceValidator.validate(jsonWithPlan("y".repeat(151)), List.of()));
        assertTrue(exPlan.getMessage().contains("150"),
                "计划类单项上限 150: " + exPlan.getMessage());
        AiAdviceValidator.validate(jsonWithPlan("y".repeat(150)), List.of());
    }

    @Test
    @DisplayName("summary:201 字拒 / 200 字过 / 空串拒")
    void summaryBoundary() {
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> AiAdviceValidator.validate(jsonWithSummary("s".repeat(201)), List.of()));
        assertTrue(ex.getMessage().contains("200"), "summary 上限 200: " + ex.getMessage());
        AiAdviceValidator.validate(jsonWithSummary("s".repeat(200)), List.of());
        IllegalArgumentException blank = assertThrows(IllegalArgumentException.class,
                () -> AiAdviceValidator.validate(jsonWithSummary(""), List.of()));
        assertTrue(blank.getMessage().contains("summary"), "空 summary: " + blank.getMessage());
    }

    @Test
    @DisplayName("disclaimer:101 字拒 / 100 字过")
    void disclaimerBoundary() {
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> AiAdviceValidator.validate(jsonWithDisclaimer("d".repeat(101)), List.of()));
        assertTrue(ex.getMessage().contains("disclaimer"),
                "disclaimer 上限 100: " + ex.getMessage());
        AiAdviceValidator.validate(jsonWithDisclaimer("d".repeat(100)), List.of());
    }

    // ------------------------------------------------------------ 内容安全

    @Test
    @DisplayName("禁用词:输出含承诺类/歧视类表述 → 拒绝")
    void forbiddenWordRejected() {
        IllegalArgumentException promise = assertThrows(IllegalArgumentException.class,
                () -> AiAdviceValidator.validate(
                        jsonWithSummary("学完本课程可以保证录用"), List.of()));
        assertTrue(promise.getMessage().contains("禁用词"), "承诺类措辞: " + promise.getMessage());
        IllegalArgumentException bias = assertThrows(IllegalArgumentException.class,
                () -> AiAdviceValidator.validate(
                        jsonWithStrengths("民族背景可作为加分项"), List.of()));
        assertTrue(bias.getMessage().contains("禁用词"), "歧视类措辞: " + bias.getMessage());
    }

    @Test
    @DisplayName("个人信息回流:输出含学生姓名/学号 → 拒绝;不包含则通过")
    void personalTokenLeakRejected() {
        String leaked = jsonWithSummary("张三同学与目标岗位的匹配情况良好");
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> AiAdviceValidator.validate(leaked,
                        List.of("张三", "202442330101")));
        assertTrue(ex.getMessage().contains("个人信息"), "指明信息回流: " + ex.getMessage());
        // 输出不含 token → 通过
        String clean = jsonWithSummary("画像与目标岗位的匹配度中等,建议补齐实践");
        LlmAdvice advice = AiAdviceValidator.validate(clean,
                List.of("张三", "202442330101"));
        assertFalse(advice.fallback(), "干净输出应通过校验");
        // 长度 < 2 的 token 与 null token 不参与回流判定
        AiAdviceValidator.validate(jsonWithSummary("某甲同学的情况概述"),
                Arrays.asList("甲", null));
    }

    // ------------------------------------------------------------ JSON 工厂(其余 6 键恒合法)

    private static String jsonWithSummary(String summary) {
        return "{ \"summary\": \"" + summary + "\", \"strengths\": [\"优势项\"],"
                + " \"gaps\": [\"缺口项\"], \"learningPlan\": [\"计划项\"],"
                + " \"interviewQuestions\": [\"问题项\"], \"resumeTips\": [\"技巧项\"],"
                + " \"disclaimer\": \"免责声明文本\" }";
    }

    private static String jsonWithStrengths(String... strengths) {
        return "{ \"summary\": \"概要文字\", \"strengths\": ["
                + items(strengths) + "], \"gaps\": [\"缺口项\"],"
                + " \"learningPlan\": [\"计划项\"], \"interviewQuestions\": [\"问题项\"],"
                + " \"resumeTips\": [\"技巧项\"], \"disclaimer\": \"免责声明文本\" }";
    }

    private static String jsonWithPlan(String... plans) {
        return "{ \"summary\": \"概要文字\", \"strengths\": [\"优势项\"],"
                + " \"gaps\": [\"缺口项\"], \"learningPlan\": ["
                + items(plans) + "], \"interviewQuestions\": [\"问题项\"],"
                + " \"resumeTips\": [\"技巧项\"], \"disclaimer\": \"免责声明文本\" }";
    }

    private static String jsonWithDisclaimer(String disclaimer) {
        return "{ \"summary\": \"概要文字\", \"strengths\": [\"优势项\"],"
                + " \"gaps\": [\"缺口项\"], \"learningPlan\": [\"计划项\"],"
                + " \"interviewQuestions\": [\"问题项\"], \"resumeTips\": [\"技巧项\"],"
                + " \"disclaimer\": \"" + disclaimer + "\" }";
    }

    private static String items(String[] values) {
        return "\"" + String.join("\", \"", values) + "\"";
    }
}