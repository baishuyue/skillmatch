package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.recommendation.ActionGuidance;
import com.dgut.skillmatch.recommendation.RequirementAudit;
import com.dgut.skillmatch.recommendation.RequirementAudit.Skill;
import com.dgut.skillmatch.recommendation.RequirementAudit.Status;

import java.util.ArrayList;
import java.util.Comparator;

/** 只压缩已核验的本轮条件和详情页建议；不解释名次，也不推断录用结果。 */
final class SelectedJobGuidance {
    private SelectedJobGuidance() {}

    static String summary(RequirementAudit audit) {
        var plan = ActionGuidance.plan(audit);
        String basis = switch (plan.kind()) {
            case VERIFY_CONFLICT -> fields(audit, Status.CONFLICT) + "与当时的档案不符。";
            case VERIFY_CONDITION -> fields(audit, Status.VERIFY) + "尚未确认，不等于不符合。";
            case VERIFY_REQUIREMENTS -> "岗位未列必需技能，不代表没有门槛。";
            case VERIFY_SKILL -> strength(audit) + plan.focus().name() + " 未填自评，不代表不会。";
            case PRACTICE -> strength(audit) + plan.focus().name() + " 自评低于参考目标。";
            case PORTFOLIO -> "所列必需技能的自评都已达到参考目标。";
        };
        String next = plan.kind() == ActionGuidance.Kind.PRACTICE
                ? "下一步练习建议（非招聘要求）：" : "下一步：";
        return "本轮生成时：" + basis + "\n" + next + plan.next();
    }

    // 详情可逐项查看完整条件；此处不展开可能很长的专业清单。
    private static String fields(RequirementAudit audit, Status status) {
        var fields = new ArrayList<String>();
        if (audit.education().status() == status) fields.add("学历");
        if (audit.graduation().status() == status) fields.add("毕业年份");
        if (audit.major().status() == status) fields.add("专业");
        return String.join("、", fields);
    }

    private static String strength(RequirementAudit audit) {
        return audit.required().stream().filter(Skill::met)
                .min(Comparator.comparing(Skill::weight).reversed().thenComparingLong(Skill::id))
                .map(skill -> skill.name() + " 自评已达到参考目标；").orElse("");
    }
}
