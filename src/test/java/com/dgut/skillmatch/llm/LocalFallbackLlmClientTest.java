package com.dgut.skillmatch.llm;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 11.2 LocalFallbackLlmClient 用例(单元,无 DB、无网)。
 * 覆盖:四种任务输出结构完整(fallback=true/固定免责声明/三列表非空)、
 * 降级码原样传递、空画像兜底文案、项目名竖线截取。
 */
class LocalFallbackLlmClientTest {

    /** F.6 固定免责声明(源码字面值,DISCLAIMER 为 private,断言用文案)。 */
    private static final String DISCLAIMER_TEXT =
            "以上建议仅供参考,不构成录用承诺;请结合自身情况判断。";

    /** 全满上下文:岗位、技能、项目、匹配结果齐全。 */
    private static AdviceContext context() {
        return new AdviceContext(
                "Java 后端开发实习生", "后端开发", "东莞",
                "4000-6000 元/月", "实习", "现场办公",
                List.of("Java", "MySQL", "Spring Boot"), List.of("Git", "Linux"),
                List.of("Java", "MySQL", "Git"), List.of("项目A|Java,MySQL,Spring Boot"),
                List.of("星图科技|后端开发实习生"), List.of("软考初级程序员"),
                List.of("Java 基础"), List.of("Redis 实践"),
                "总分 68.5,等级 良好,置信度 72.0%",
                "68.5", "良好", "72.0%",
                "本科在读", "计算机科学与技术", "实习准备期怎么安排?");
    }

    /** 全空上下文:列表全空、文本字段空、question 为 null。 */
    private static AdviceContext emptyContext() {
        return new AdviceContext(
                "", "", "", "", "", "",
                List.of(), List.of(), List.of(), List.of(),
                List.of(), List.of(), List.of(), List.of(),
                "", "", "", "", "", "", null);
    }

    // ------------------------------------------------------------ 结构完整性

    @Test
    @DisplayName("四种任务:fallback=true、免责声明固定、三列表均非空")
    void fourTasksProduceStructuredAdvice() {
        LocalFallbackLlmClient client = new LocalFallbackLlmClient();
        for (AiTask task : AiTask.values()) {
            LlmAdvice advice = client.advise(task, context(), "LLM-001");
            assertTrue(advice.fallback(), task.label() + " 输出应为本地回退内容");
            assertEquals(DISCLAIMER_TEXT, advice.disclaimer(),
                    task.label() + " 使用固定免责声明");
            assertTrue(!advice.summary().isBlank(), task.label() + " summary 非空");
            assertTrue(!advice.learningPlan().isEmpty(),
                    task.label() + " 学习计划非空");
            assertTrue(!advice.interviewQuestions().isEmpty(),
                    task.label() + " 面试问题非空");
            assertTrue(!advice.resumeTips().isEmpty(),
                    task.label() + " 简历技巧非空");
            assertTrue(!advice.strengths().isEmpty(),
                    task.label() + " 优势列表承接上下文");
        }
    }

    @Test
    @DisplayName("降级码原样传递:LLM-001 / LLM-002 / LLM-003")
    void fallbackCodePassthrough() {
        LocalFallbackLlmClient client = new LocalFallbackLlmClient();
        for (String code : new String[]{"LLM-001", "LLM-002", "LLM-003"}) {
            LlmAdvice advice = client.advise(AiTask.MATCH_EXPLAIN, context(), code);
            assertEquals(code, advice.fallbackCode(), "降级码应原样进入回退内容");
        }
    }

    // ------------------------------------------------------------ 上下文利用

    @Test
    @DisplayName("MATCH_EXPLAIN:summary 承接总分/等级/置信度/岗位,列表承接上下文")
    void matchExplainUsesContext() {
        LlmAdvice advice = new LocalFallbackLlmClient()
                .advise(AiTask.MATCH_EXPLAIN, context(), "LLM-002");
        assertTrue(advice.summary().contains("68.5"), "含总分文本");
        assertTrue(advice.summary().contains("良好"), "含等级文本");
        assertTrue(advice.summary().contains("72.0%"), "含置信度文本");
        assertTrue(advice.summary().contains("Java 后端开发实习生"), "含岗位名");
        assertEquals(List.of("Java 基础"), advice.strengths(), "优势列表来自上下文");
        assertEquals(List.of("Redis 实践"), advice.gaps(), "缺口列表来自上下文");
        assertTrue(advice.learningPlan().get(0).contains("Redis 实践"),
                "计划首条围绕最大缺口");
    }

    @Test
    @DisplayName("RESUME_ADVICE:项目名取竖线前段,学习计划围绕必需技能")
    void resumeAdviceUsesProjectName() {
        LlmAdvice advice = new LocalFallbackLlmClient()
                .advise(AiTask.RESUME_ADVICE, context(), "LLM-001");
        assertTrue(advice.resumeTips().get(1).contains("项目A"),
                "项目条目「名字|技术栈」取竖线前的名字");
        assertTrue(advice.learningPlan().get(0).contains("Spring Boot"),
                "补齐计划围绕岗位必需技能");
    }

    // ------------------------------------------------------------ 空画像兜底

    @Test
    @DisplayName("JOB_QA:question 为 null → 兜底「求职准备」;jobTitle 空 → 「目标岗位」")
    void qaQuestionNullFallbackText() {
        LlmAdvice advice = new LocalFallbackLlmClient()
                .advise(AiTask.JOB_QA, emptyContext(), "LLM-001");
        assertTrue(advice.summary().contains("求职准备"), "question null 的兜底文案");
        assertTrue(advice.summary().contains("目标岗位"), "jobTitle 空的兜底文案");
        assertTrue(!advice.learningPlan().isEmpty(), "空画像仍给出可用计划");
    }

    @Test
    @DisplayName("全空上下文:四种任务都不抛异常,空列表有兜底文案")
    void emptyContextSafeForAllTasks() {
        LocalFallbackLlmClient client = new LocalFallbackLlmClient();
        for (AiTask task : AiTask.values()) {
            LlmAdvice advice = client.advise(task, emptyContext(), "LLM-003");
            assertTrue(!advice.summary().isBlank(),
                    task.label() + " 空画像仍能生成 summary(兜底文案)");
            assertTrue(!advice.disclaimer().isBlank());
        }
        // 空列表 join 兜底为「无」,不会拼出 null 字样
        LlmAdvice match = client.advise(AiTask.MATCH_EXPLAIN, emptyContext(), "LLM-002");
        assertTrue(match.summary().contains("无"),
                "空优势/缺口列表 join 兜底为「无」: " + match.summary());
    }
}