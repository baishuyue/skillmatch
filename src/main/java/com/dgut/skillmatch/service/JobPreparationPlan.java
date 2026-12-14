package com.dgut.skillmatch.service;

import com.dgut.skillmatch.model.EducationRequirement;
import com.dgut.skillmatch.model.RequirementType;
import com.dgut.skillmatch.recommendation.SkillTaskGuide;
import com.dgut.skillmatch.repository.JobComparisonDao.Profile;
import com.dgut.skillmatch.service.JobComparisonService.ComparedJob;
import com.dgut.skillmatch.service.JobComparisonService.SkillCheck;
import com.dgut.skillmatch.service.JobComparisonService.Status;
import com.dgut.skillmatch.service.JobComparisonService.TrainingTarget;

import java.util.ArrayList;
import java.util.List;

/** 从本次对比快照计算，不改变原始技能矩阵、推荐和自评。 */
public record JobPreparationPlan(int selected, List<Notice> notices, List<Exercise> exercises,
                                 List<String> missingSkills) {
    public record Notice(long jobId, List<String> conflicts, List<String> verify) {}
    public record Impact(long jobId, int remainingGaps, int unassessed) {}
    public record Exercise(TrainingTarget target, SkillTaskGuide.Task task, List<Impact> impacts) {}

    static JobPreparationPlan build(Profile profile, List<ComparedJob> jobs) {
        var notices = new ArrayList<Notice>();
        var candidates = new ArrayList<ComparedJob>();
        for (ComparedJob job : jobs) {
            Notice check = check(profile, job);
            if (check.conflicts().isEmpty() && check.verify().isEmpty()) {
                candidates.add(job);
            } else {
                notices.add(check);
            }
        }

        // 必须先排除待核实岗位再枚举门槛；简单过滤旧的前三项可能遗漏真正共用的技能。
        var exercises = JobComparisonService.targets(candidates).stream().map(goal -> {
            var impacts = candidates.stream().filter(job -> goal.jobIds().contains(job.jobId()))
                    .map(job -> new Impact(job.jobId(), job.belowCount() - 1, job.unknownCount())).toList();
            return new Exercise(goal, SkillTaskGuide.of(goal.skillName(), goal.targetLevel()), impacts);
        }).toList();
        var missing = candidates.stream().flatMap(job -> job.skills().stream())
                .filter(s -> s.importance() == RequirementType.REQUIRED && s.status() == Status.UNKNOWN)
                .map(SkillCheck::skillName).distinct().toList();
        return new JobPreparationPlan(jobs.size(), List.copyOf(notices), exercises, missing);
    }

    private static Notice check(Profile profile, ComparedJob job) {
        var conflict = new ArrayList<String>();
        var verify = new ArrayList<String>();
        var listing = job.listing();
        var education = listing.education();
        if (education == null) {
            verify.add("学历要求未列明");
        } else if (education != EducationRequirement.ANY) {
            if (profile.education() == null) {
                verify.add("未填学历，岗位要求" + education.label() + "及以上");
            } else if (!profile.education().meets(education)) {
                conflict.add("学历为" + profile.education().label() + "，岗位要求" + education.label() + "及以上");
            }
        }
        Integer from = listing.firstYear(), to = listing.lastYear(), year = profile.graduationYear();
        if (from != null && to != null && from > to) {
            verify.add("岗位毕业年份范围异常");
        } else if (from != null || to != null) {
            if (year == null) {
                verify.add("未填毕业年份");
            } else if (from != null && year < from) {
                conflict.add(year + " 届早于要求的 " + from + " 届");
            } else if (to != null && year > to) {
                conflict.add(year + " 届晚于要求的 " + to + " 届");
            }
        }
        // 与条件核对一致：专业别名或相近专业是否可接受，不能仅凭编号判定。
        if (job.verifyMajor()) verify.add("必需专业未匹配，请核对岗位原文");
        return new Notice(job.jobId(), List.copyOf(conflict), List.copyOf(verify));
    }
}
