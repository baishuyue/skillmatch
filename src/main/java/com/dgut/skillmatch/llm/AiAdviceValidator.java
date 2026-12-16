package com.dgut.skillmatch.llm;

import com.dgut.skillmatch.resume.PiiRedactor;
import com.dgut.skillmatch.util.JsonUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * F.5 输出校验:合法 JSON、无 Markdown 代码块、字段不多不少、
 * 数组至多 5 条、单项长度上限、summary 非空、禁用词、个人信息不回流。
 * 校验失败一律抛 IllegalArgumentException(服务层映射为 LLM-003 并降级)。
 */
final class AiAdviceValidator {

    /** F.4 字段集:与模型输出键集完全一致才通过(additionalProperties: false)。 */
    private static final Set<String> REQUIRED_KEYS = Set.of(
            "summary", "strengths", "gaps", "learningPlan",
            "interviewQuestions", "resumeTips", "disclaimer");

    private static final int MAX_ITEMS = 5;
    private static final int SUMMARY_MAX = 200;
    private static final int DISCLAIMER_MAX = 100;
    private static final int SKILL_ITEM_MAX = 100;
    private static final int PLAN_ITEM_MAX = 150;

    /** 禁用词(不得保证录用/歧视性表述)。 */
    private static final String[] FORBIDDEN_WORDS = {
            "保证录用", "百分百", "包过", "一定通过", "内推保过",
            "性别", "年龄", "民族", "籍贯", "院校歧视"
    };

    private AiAdviceValidator() {
    }

    /**
     * 校验模型输出。personalTokens 为学生姓名/学号/手机号/邮箱等
     * 不应出现在输出中的字样(出现在输出里即视为信息回流,拒绝)。
     */
    static LlmAdvice validate(String rawJson, List<String> personalTokens) {
        if (rawJson == null || rawJson.isBlank()) {
            throw new IllegalArgumentException("输出为空");
        }
        String text = rawJson.trim();
        if (text.contains("```")) {
            throw new IllegalArgumentException("输出包含 Markdown 代码块");
        }
        Map<String, Object> map;
        try {
            map = JsonUtils.readMap(text);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("输出不是合法 JSON 对象");
        }
        if (map == null || !REQUIRED_KEYS.equals(map.keySet())) {
            throw new IllegalArgumentException("字段不完整或包含多余字段");
        }
        String summary = stringField(map, "summary", SUMMARY_MAX);
        if (summary.isBlank()) {
            throw new IllegalArgumentException("summary 不能为空");
        }
        String disclaimer = stringField(map, "disclaimer", DISCLAIMER_MAX);
        List<String> strengths = listField(map, "strengths", SKILL_ITEM_MAX);
        List<String> gaps = listField(map, "gaps", SKILL_ITEM_MAX);
        List<String> learningPlan = listField(map, "learningPlan", PLAN_ITEM_MAX);
        List<String> interviewQuestions = listField(map, "interviewQuestions", PLAN_ITEM_MAX);
        List<String> resumeTips = listField(map, "resumeTips", PLAN_ITEM_MAX);
        // 检查解码后的字段，不能让 JSON 的 Unicode 转义绕开校验。
        text = JsonUtils.toJson(map);
        if (!PiiRedactor.redact(text, null, null).equals(text)) {
            throw new IllegalArgumentException("输出含联系方式或证件号");
        }
        for (String word : FORBIDDEN_WORDS) {
            if (text.contains(word)) {
                throw new IllegalArgumentException("输出包含禁用词");
            }
        }
        if (personalTokens != null) {
            for (String token : personalTokens) {
                if (token != null && token.length() >= 2 && text.contains(token)) {
                    throw new IllegalArgumentException("输出包含学生个人信息");
                }
            }
        }
        return new LlmAdvice(summary, strengths, gaps, learningPlan,
                interviewQuestions, resumeTips, disclaimer, false, null);
    }

    private static String stringField(Map<String, Object> map, String key, int maxLength) {
        Object value = map.get(key);
        if (!(value instanceof String text)) {
            throw new IllegalArgumentException(key + " 必须是字符串");
        }
        if (text.length() > maxLength) {
            throw new IllegalArgumentException(key + " 超过最大长度 " + maxLength);
        }
        return text;
    }

    private static List<String> listField(Map<String, Object> map, String key, int itemMaxLength) {
        Object value = map.get(key);
        if (!(value instanceof List<?> items)) {
            throw new IllegalArgumentException(key + " 必须是数组");
        }
        if (items.size() > MAX_ITEMS) {
            throw new IllegalArgumentException(key + " 超过 " + MAX_ITEMS + " 条");
        }
        List<String> result = new ArrayList<>(items.size());
        for (Object item : items) {
            if (!(item instanceof String text)) {
                throw new IllegalArgumentException(key + " 的元素必须是字符串");
            }
            if (text.length() > itemMaxLength) {
                throw new IllegalArgumentException(key + " 的元素超过最大长度 " + itemMaxLength);
            }
            result.add(text);
        }
        return result;
    }
}