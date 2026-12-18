package com.dgut.skillmatch.service;

import com.dgut.skillmatch.model.RequirementType;
import com.dgut.skillmatch.recommendation.SkillTaskGuide;
import com.dgut.skillmatch.service.JobComparisonService.Comparison;
import com.dgut.skillmatch.service.JobComparisonService.ComparedJob;
import com.dgut.skillmatch.service.JobComparisonService.SkillCheck;
import com.dgut.skillmatch.service.JobComparisonService.Status;

import java.util.Comparator;
import java.util.List;

/** Read-only fallback for an existing, authorized comparison. It neither ranks roles nor verifies work. */
public final class IndividualPreparation {
    private IndividualPreparation() {}

    public enum Kind { QUALIFICATION, CHECK_LISTING, SELF_CHECK, PRACTICE, PREPARE_PROOF }
    public record MissingSkill(long id, String name) {}
    public record Step(long jobId, Kind kind, String reason, String action, String proof, MissingSkill missing, SkillCheck practice) {
        public Step(long jobId, Kind kind, String reason, String action, String proof) {
            this(jobId, kind, reason, action, proof, null, null);
        }

        /** Describes the inputs actually used; no database timestamp here verifies an employer requirement. */
        public String basis() {
            return switch (kind) {
                case QUALIFICATION -> "判断依据：站内资格记录与你的档案；待核实不等于不符合。";
                case CHECK_LISTING -> "判断依据：站内必需技能记录缺失或不完整，不能据此推断招聘方没有要求。";
                case SELF_CHECK -> "判断依据：站内必需技能记录；你的这项自评尚未填写。";
                case PRACTICE, PREPARE_PROOF -> "判断依据：站内必需技能记录及你填写的技能自评。";
            };
        }
    }

    public static List<Step> fallback(Comparison comparison) {
        if (!comparison.profile().present()) return List.of();
        var plan = comparison.preparation();
        if (!plan.exercises().isEmpty()) return List.of();
        return comparison.jobs().stream().map(job -> next(job, plan)).toList();
    }

    private static Step next(ComparedJob job, JobPreparationPlan plan) {
        long id = job.jobId();
        var notice = plan.notices().stream().filter(n -> n.jobId() == id).findFirst();
        if (notice.isPresent()) {
            String reason = notice.get().conflicts().isEmpty() ? "资格条件尚待核实。" : "当前档案与已列资格条件有冲突。";
            return new Step(id, Kind.QUALIFICATION, reason, "先核对上方列出的条件，再决定是否为这个岗位准备作品。", "");
        }
        var required = job.skills().stream().filter(s -> s.importance() == RequirementType.REQUIRED).toList();
        if (required.isEmpty() || required.stream().anyMatch(s -> !consistent(s))) {
            return new Step(id, Kind.CHECK_LISTING, "未列必需技能，或必需项记录不完整。",
                    "先打开岗位详情核对要求，不能据此判断是否达标。", "");
        }
        var gap = required.stream().filter(s -> s.status() == Status.BELOW)
                .min(Comparator.<SkillCheck>comparingInt(s -> s.requiredLevel() - s.currentLevel())
                        .thenComparingLong(SkillCheck::skillId));
        if (gap.isPresent()) {
            var s = gap.get();
            var task = SkillTaskGuide.of(s.skillName(), s.requiredLevel());
            return new Step(id, Kind.PRACTICE,
                    s.skillName() + "是该岗位必需项：你自评“" + SkillTaskGuide.action(s.currentLevel())
                            + "”，站内记录要求“" + SkillTaskGuide.action(s.requiredLevel()) + "”。",
                    "先练这项已明确、与目标相差档数最少的技能：" + task.work(), task.proof(), null, s);
        }
        var missing = required.stream().filter(s -> s.status() == Status.UNKNOWN)
                .min(Comparator.comparingLong(SkillCheck::skillId));
        if (missing.isPresent()) {
            var s = missing.get();
            return new Step(id, Kind.SELF_CHECK, s.skillName() + "是必需项，但你还没有自评。",
                    "对照“" + SkillTaskGuide.action(s.requiredLevel()) + "”回想一次实际经历，再到技能画像填写；未评不代表不会。", "",
                    new MissingSkill(s.skillId(), s.skillName()), null);
        }
        return new Step(id, Kind.PREPARE_PROOF, "已列必需技能的自评均达到站内记录的门槛。",
                "挑一项与职责最相关的实际作品，标出你的贡献和可复查的结果。自评不是能力认证或录用承诺。", "");
    }

    private static boolean consistent(SkillCheck s) {
        if (s.skillName() == null || s.skillName().isBlank() || s.skillId() <= 0 ||
                s.requiredLevel() < 1 || s.requiredLevel() > 5) return false;
        if (s.currentLevel() == null) return s.status() == Status.UNKNOWN;
        return s.currentLevel() >= 1 && s.currentLevel() <= 5 &&
                s.status() == (s.currentLevel() < s.requiredLevel() ? Status.BELOW : Status.MET);
    }
}
