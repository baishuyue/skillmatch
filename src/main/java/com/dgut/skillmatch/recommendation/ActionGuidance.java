package com.dgut.skillmatch.recommendation;

import com.dgut.skillmatch.recommendation.RequirementAudit.Skill;
import com.dgut.skillmatch.recommendation.RequirementAudit.Status;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * G1 reads one validated Q1 snapshot only. No ranking, profile lookup, estimated hours,
 * proof verification or new employer requirements. A missing self-rating is not a low one.
 */
public final class ActionGuidance {
    private ActionGuidance() {}

    public enum Kind {
        VERIFY_CONFLICT("先核实不符项"), VERIFY_CONDITION("先核对申请条件"),
        VERIFY_REQUIREMENTS("先确认岗位任务"), VERIFY_SKILL("先核对经历"),
        PRACTICE("下一步练习"), PORTFOLIO("整理已有作品");

        private final String label;

        Kind(String label) { this.label = label; }
        public String label() { return label; }
    }

    /** focus is absent when eligibility or the job description itself needs checking. */
    public record Plan(Kind kind, Skill focus, String reason, String next, String evidence, String check) {}

    private static final Comparator<Skill> PRIORITY = Comparator
            .comparingInt((Skill s) -> s.level() == null ? 0 : s.met() ? 2 : 1)
            .thenComparing(Skill::weight, Comparator.reverseOrder())
            .thenComparingLong(Skill::id);

    static Optional<Skill> first(RequirementAudit audit) {
        return audit.required().stream().min(PRIORITY);
    }

    /** 从完整快照取可练的必需差距，首项须与详情建议一致；不使用截断的评分摘要。 */
    public static List<Skill> practiceSkills(RequirementAudit audit) {
        if (plan(audit).kind() != Kind.PRACTICE) return List.of();
        return audit.required().stream().filter(s -> s.level() != null && !s.met())
                .sorted(PRIORITY).toList();
    }

    public static Plan plan(RequirementAudit audit) {
        var conflicts = conditions(audit, Status.CONFLICT);
        if (!conflicts.isEmpty()) {
            return new Plan(Kind.VERIFY_CONFLICT, null, conflicts + "与当时的档案不符。技能分不能抵消这一点。",
                    "对照招聘原文核实门槛，检查档案是否填错，查找是否有明确的例外条款。",
                    "保留原文中的条件、例外说明和出处。",
                    "更正档案后重新生成推荐。若条件确实不符且没有例外，优先看其他岗位。");
        }
        var pending = conditions(audit, Status.VERIFY);
        if (!pending.isEmpty()) {
            boolean major = audit.major().status() == Status.VERIFY;
            return new Plan(Kind.VERIFY_CONDITION, null, pending + "尚不能确认。缺少信息不等于不符合。",
                    major ? "对照原文和档案逐项核实，留意是否接受相近专业。"
                            : "对照招聘原文和个人档案，确认是档案缺项，还是岗位条件未写清。",
                    major ? "记下原文列出的专业范围、相关条件和自己的专业全称。"
                            : "记下原文中的要求、出处和档案对应的实际信息。",
                    "能核实的按事实补全后重新生成；原文没写清的保留待核对状态。");
        }
        if (audit.required().isEmpty()) {
            return new Plan(Kind.VERIFY_REQUIREMENTS, null,
                    "这条记录没有列出必需技能，不能据此推断没有门槛。",
                    "查看岗位原文，找出一项日常任务和完成它的最低要求。",
                    "分别摘记必需条件、加分项及出处。",
                    "只把明确要求当门槛；若原文仍不清楚，先不安排针对性练习。");
        }
        return forSkill(first(audit).orElseThrow());
    }

    private static String conditions(RequirementAudit audit, Status status) {
        var fields = new ArrayList<String>();
        if (audit.education().status() == status) fields.add("学历「" + audit.education().requirement() + "」");
        if (audit.graduation().status() == status) fields.add("毕业年份「" + audit.graduation().requirement() + "」");
        if (audit.major().status() == status) fields.add("专业「" + audit.major().requirement() + "」");
        return String.join("、", fields);
    }

    /** Secondary choices in the same report never override the primary reason or eligibility gate. */
    public static Plan inspect(RequirementAudit audit, Skill skill) {
        var primary = plan(audit);
        if (primary.focus() == null || !audit.required().contains(skill)) {
            throw new IllegalArgumentException("只能核对本次推荐中的必需技能，且须先核对申请条件");
        }
        return forSkill(skill);
    }

    private static Plan forSkill(Skill skill) {
        String name = skill.name();
        String goal = SkillTaskGuide.action(skill.target());
        var example = SkillTaskGuide.of(name, skill.target());
        if (skill.level() == null) {
            return new Plan(Kind.VERIFY_SKILL, skill, name + " 未填自评，不能判断是否有差距。参考目标：「" + goal + "」。",
                    "回想是否用过 " + name + "。哪部分自己完成，哪部分需要帮助？",
                    "如有记录，可对照这个示例：" + example.proof(),
                    "按实际做过的部分自评，不确定就留空。补充后重新生成推荐。");
        }
        String reason = name + " 的自评是「" + SkillTaskGuide.action(skill.level()) + "」，参考目标是「" + goal + "」。";
        if (skill.met()) {
            return new Plan(Kind.PORTFOLIO, skill, reason + "自评已达到参考目标。",
                    "从已有作品中选一个用到 " + name + " 的实例，说清个人贡献和结果。",
                    "保留脱敏的作品片段、输入和结果，注明哪些部分是你独立完成的。",
                    "对照作品自查示例：" + example.proof());
        }
        // One achievable step, not an unsupported jump from introductory use to expert work.
        int step = skill.level() + 1;
        var task = SkillTaskGuide.of(name, step);
        String practice = step == skill.target() ? task.work()
                : "先练「" + SkillTaskGuide.action(step) + "」：" + task.work();
        return new Plan(Kind.PRACTICE, skill, reason, practice,
                "保存一份可复查的练习记录，写下输入、关键步骤、预期与实际结果。",
                task.proof() + "能复现后，再按真实表现调整自评。");
    }
}
