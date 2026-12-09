package com.dgut.skillmatch.llm;

import java.util.List;

/**
 * 本地降级建议(F.6 模板):AI 未配置(LLM-001)、网络失败(LLM-002)
 * 或输出不合法(LLM-003)时,不调用远端,直接用画像数据拼出可用的本地建议。
 *
 * <p>刻意<b>不</b>实现 LlmClient:它不是远端协议的另一种实现,而是绕过协议的
 * 兜底路径。两者类型不同,装配时不会误把本地模板当作远端实现注入。
 */
public class LocalFallbackLlmClient {

    private static final String DISCLAIMER =
            "以上建议仅供参考,不构成录用承诺;请结合自身情况判断。";

    public LlmAdvice advise(AiTask task, AdviceContext c, String fallbackCode) {
        return switch (task) {
            case MATCH_EXPLAIN -> matchExplain(c, fallbackCode);
            case RESUME_ADVICE -> resumeAdvice(c, fallbackCode);
            case MOCK_INTERVIEW -> interviewAdvice(c, fallbackCode);
            case JOB_QA -> qaAdvice(c, fallbackCode);
        };
    }

    private LlmAdvice matchExplain(AdviceContext c, String code) {
        String topGap = firstOr(c.gaps(), "岗位要求的必需技能");
        String summary = "你与目标岗位「" + c.jobTitle() + "」的总分是 " + c.totalScoreText()
                + "(" + c.matchLevelText() + "),置信度 " + c.confidenceText()
                + "。优势技能:" + join(c.strengths())
                + ";主要缺口:" + join(c.gaps())
                + "。建议优先补齐 " + topGap + ",再用一个完整项目把能力展示出来。";
        List<String> learningPlan = List.of(
                "系统补齐 " + topGap + " 的基础知识",
                "完成一个完整小项目,把 " + topGap + " 应用到实践中",
                "对照岗位必需技能(" + join(c.requiredSkills()) + ")逐项自评并记录证据",
                "准备 2-3 个能说明能力边界的项目问题");
        List<String> interviewQuestions = List.of(
                "请介绍一个你最熟悉的项目,以及你在其中的角色。",
                "项目中最大的技术难点是什么,你是怎么解决的?",
                "你如何看待这个岗位需要的技术栈与你的差距?",
                "如果给你一个月时间准备,你的学习计划是什么?",
                "你还有什么想问面试官的?");
        List<String> resumeTips = List.of(
                "把与「" + c.jobTitle() + "」直接相关的技能放在简历技能栏最前面。",
                "项目经历按「动作+技术栈+可量化结果」重写。",
                "删掉与目标岗位无关的长篇描述,保持一页。",
                "技术栈只写真正能讲清楚的,不要堆名词。");
        return new LlmAdvice(summary, List.copyOf(c.strengths()), List.copyOf(c.gaps()),
                learningPlan, interviewQuestions, resumeTips, DISCLAIMER, true, code);
    }

    private LlmAdvice resumeAdvice(AdviceContext c, String code) {
        String projectName = c.projects().isEmpty()
                ? "你的目标项目" : firstNameOf(c.projects().get(0));
        String summary = "针对岗位「" + c.jobTitle() + "」,简历应优先呈现与必需技能("
                + join(c.requiredSkills()) + ")直接相关的项目与证据;"
                + "次要技能放在后面,无关内容删减。";
        List<String> resumeTips = List.of(
                "把与岗位必需技能相关的项目经历放在最前面。",
                "项目「" + projectName + "」按「动作+技术栈+可量化结果」重写描述。",
                "技能栏只写真实掌握的技能,并标注掌握程度。",
                "删掉与岗位无关的内容,保持一页纸以内。");
        List<String> learningPlan = List.of(
                "对照岗位必需技能清单(" + join(c.requiredSkills()) + ")补齐缺口。",
                "把最有说服力的项目打磨到可以讲 5 分钟。");
        List<String> interviewQuestions = List.of(
                "介绍一个与「" + c.jobTitle() + "」最相关的项目。",
                "项目中用到的核心技术与选型理由是什么?",
                "项目结果如何衡量,数据是什么?",
                "如果重来一次,你会改进什么?");
        return new LlmAdvice(summary, List.copyOf(c.strengths()), List.copyOf(c.gaps()),
                learningPlan, interviewQuestions, resumeTips, DISCLAIMER, true, code);
    }

    private LlmAdvice interviewAdvice(AdviceContext c, String code) {
        String topSkill = firstOr(c.strengths(), "你最有把握的技能");
        String topGap = firstOr(c.gaps(), "岗位必需技能");
        String summary = "以下是针对「" + c.jobTitle() + "」的模拟面试问题,"
                + "建议逐条写下要点,再对照岗位要求自评覆盖度。";
        List<String> interviewQuestions = List.of(
                "请用 2 分钟介绍你自己,并说明为什么适合「" + c.jobTitle() + "」。(" + topSkill + ")",
                "详细介绍一个最能体现「" + topSkill + "」能力的项目:背景、角色、难点与结果。",
                "你如何理解「" + topGap + "」?在目前的项目里怎么用的?",
                "如果团队里有人反对你的技术方案,你会怎么处理?",
                "你还有什么问题想问面试官?");
        List<String> learningPlan = List.of(
                "每个问题写 3-5 条要点,并练习口头表达。",
                "为每个项目准备「背景-难点-动作-结果」四段式。",
                "复习岗位必需技能(" + join(c.requiredSkills()) + ")的原理性知识。");
        List<String> resumeTips = List.of(
                "把项目中的量化结果(数据、性能、成果)写进简历。",
                "按岗位关键词调整技能栏顺序。");
        return new LlmAdvice(summary, List.copyOf(c.strengths()), List.copyOf(c.gaps()),
                learningPlan, interviewQuestions, resumeTips, DISCLAIMER, true, code);
    }

    private LlmAdvice qaAdvice(AdviceContext c, String code) {
        String question = c.question() == null ? "求职准备" : c.question();
        String jobLabel = c.jobTitle().isBlank() ? "目标岗位" : c.jobTitle();
        String summary = "关于「" + question + "」:建议先明确" + jobLabel
                + "的核心要求,再对照自己的技能清单(" + join(c.studentSkills())
                + ")找出差距,优先补齐缺口并积累可展示的证据。";
        List<String> learningPlan = List.of(
                "对照目标岗位要求列出技能差距清单。",
                "优先补齐最大缺口技能,并用项目或实习积累证据。",
                "每两周复盘一次学习进度并调整计划。");
        List<String> interviewQuestions = List.of(
                "介绍一个你最近完成的学习或项目成果。",
                "你如何评估自己与目标岗位的差距?",
                "下一步最想补齐的能力是什么,为什么?");
        List<String> resumeTips = List.of(
                "把学习成果转化为简历上可写的条目。",
                "保持技能描述与真实水平一致。");
        return new LlmAdvice(summary, List.copyOf(c.strengths()), List.copyOf(c.gaps()),
                learningPlan, interviewQuestions, resumeTips, DISCLAIMER, true, code);
    }

    private static String join(List<String> items) {
        return items.isEmpty() ? "无" : String.join("、", items);
    }

    private static String firstOr(List<String> items, String fallback) {
        return items.isEmpty() ? fallback : items.get(0);
    }

    /** 项目条目形如「名字|技术栈」,取竖线前的名字。 */
    private static String firstNameOf(String project) {
        int bar = project.indexOf('|');
        return bar < 0 ? project : project.substring(0, bar);
    }
}