package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.recommendation.EvidenceRanker.Check;
import com.dgut.skillmatch.recommendation.SkillTaskGuide;

import java.util.Locale;

/** 仅解释自评动作；未知不作零分，示例不进入自评、评分或佐证字段。 */
final class SkillReflection {
    private SkillReflection() {}

    static String example(String skill, Integer level) {
        if (skill == null || skill.isBlank() || level == null) {
            return "还没自评。先选自己实际做过的任务，不确定可暂不填写。";
        }
        var task = SkillTaskGuide.of(skill, level);
        return "自查示例  ·  " + task.work() + "\n可用证据  ·  " + task.proof();
    }

    static String numeric(Check check, boolean temporary) {
        var skill = check.requirement();
        String source = temporary ? "临时自评 " : "自评 ";
        String state = switch (check.state()) {
            case MET -> source + check.level() + " 级，已对上";
            case BELOW -> source + check.level() + " 级，差 " + (skill.minLevel() - check.level()) + " 级";
            case UNKNOWN -> "未填自评，待核对";
        };
        return skill.importance().label() + "  ·  " + skill.skillName() + " 目标 " + skill.minLevel()
                + " 级    " + state + String.format(Locale.ROOT, "    权重 %.2f", check.weight());
    }

    static String comparison(Check check, boolean temporary) {
        var skill = check.requirement();
        String source = temporary ? "临时自评：" : "自评：";
        String state = switch (check.state()) {
            case UNKNOWN -> "未填自评，待核对";
            case BELOW -> source + SkillTaskGuide.action(check.level()) + "，可对照示例练习";
            case MET -> source + SkillTaskGuide.action(check.level()) + "，已对上";
        };
        return skill.importance().label() + "  ·  " + skill.skillName()
                + "  /  目标：" + SkillTaskGuide.action(skill.minLevel()) + "  /  " + state
                + "\n自查示例（非招聘原文）：" + SkillTaskGuide.of(skill.skillName(), skill.minLevel()).work();
    }
}
