package com.dgut.skillmatch.llm;

import com.dgut.skillmatch.resume.PiiRedactor;

import java.text.Normalizer;
import java.util.List;
import java.util.regex.Pattern;

/** 同一份只读文本用于发送前预览和实际请求。不拼接原始简历、实习、项目或证书。 */
final class AdvicePrompt {
    private static final Pattern SECRET = Pattern.compile(
            "(?i)(?:sk-[A-Za-z0-9_-]{8,}|Bearer\\s+\\S+|(?:api[_ -]?key|密钥)\\s*[:=：]\\s*\\S+)");
    private static final Pattern HIDDEN = Pattern.compile("[\\p{Cc}\\p{Cf}]");

    private AdvicePrompt() {}

    static boolean containsSecret(String question) {
        return SECRET.matcher(Normalizer.normalize(question, Normalizer.Form.NFKC)).find();
    }

    static String render(AiTask task, AdviceContext c, List<String> tokens, boolean own) {
        StringBuilder text = new StringBuilder("任务：").append(switch (task) {
            case MATCH_EXPLAIN -> "解释匹配依据，推荐下一步可以验证成效的练习。";
            case RESUME_ADVICE -> "围绕岗位要求给出简历改写方法，不编造项目经历或业绩。";
            case MOCK_INTERVIEW -> "给出与岗位相关的面试问题和每题的准备要点。";
            case JOB_QA -> "直接回答求职问题并给出具体操作。";
        });
        if (!c.jobTitle().isBlank()) {
            line(text, "岗位", c.jobTitle(), tokens);
            list(text, "必需技能", c.requiredSkills(), tokens);
            list(text, "加分技能", c.preferredSkills(), tokens);
        }
        if (own) {
            list(text, "技能自评（1 至 5）", c.studentSkills(), tokens);
            if (task == AiTask.MATCH_EXPLAIN) {
                line(text, "已有匹配分", c.totalScoreText(), tokens);
                list(text, "已匹配技能", c.strengths(), tokens);
                list(text, "待核对技能", c.gaps(), tokens);
            }
        }
        if (c.question() != null) line(text, "问题", c.question(), tokens);
        return text.toString();
    }

    private static void list(StringBuilder out, String key, List<String> values, List<String> tokens) {
        if (!values.isEmpty()) line(out, key, String.join("、", values.stream().limit(20).toList()), tokens);
    }

    private static void line(StringBuilder out, String key, String value, List<String> tokens) {
        String clean = HIDDEN.matcher(Normalizer.normalize(value, Normalizer.Form.NFKC)).replaceAll(" ");
        clean = PiiRedactor.redact(clean, null, null);
        for (String token : tokens) {
            if (!token.isBlank()) {
                clean = Pattern.compile(Pattern.quote(Normalizer.normalize(token.trim(), Normalizer.Form.NFKC)),
                        Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE).matcher(clean).replaceAll("[已隐藏]");
            }
        }
        clean = SECRET.matcher(clean).replaceAll("[已隐藏]");
        out.append('\n').append(key).append("：").append(clean);
    }
}
