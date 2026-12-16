package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.model.RequirementType;
import com.dgut.skillmatch.service.JobComparisonService.Comparison;
import com.dgut.skillmatch.service.JobComparisonService.SkillCheck;
import com.dgut.skillmatch.service.JobComparisonService.Status;
import com.dgut.skillmatch.service.JobPreparationPlan;
import com.dgut.skillmatch.service.JobPreparationPlan.Exercise;
import com.dgut.skillmatch.service.JobPreparationPlan.Impact;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** 只把本次练习已纳入的岗位投影成只读详情，不重新判断资格、计分或查询。 */
record JobThresholdDetails(int selfLevel, int targetLevel, List<Threshold> thresholds) {
    record Threshold(int selectionIndex, String title, String company, int minimum) {}

    JobThresholdDetails {
        thresholds = List.copyOf(thresholds);
    }

    static Optional<JobThresholdDetails> from(Comparison comparison, JobPreparationPlan plan, Exercise exercise) {
        if (plan.selected() != comparison.jobs().size() || !comparison.profile().present()
                || plan.exercises().stream().noneMatch(candidate -> candidate == exercise)) {
            return Optional.empty();
        }
        var goal = exercise.target();
        var included = exercise.impacts().stream().map(Impact::jobId).toList();
        if (included.size() < 2 || !included.equals(goal.jobIds())
                || new HashSet<>(included).size() != included.size()
                || plan.notices().stream().anyMatch(notice -> included.contains(notice.jobId()))
                || goal.skillId() <= 0 || goal.skillName() == null || goal.skillName().isBlank()
                || !validLevel(goal.currentLevel()) || !validLevel(goal.targetLevel())
                || goal.targetLevel() <= goal.currentLevel()) {
            return Optional.empty();
        }
        var selection = new HashMap<Long, Integer>();
        for (int i = 0; i < comparison.jobs().size(); i++) {
            long id = comparison.jobs().get(i).jobId();
            if (id <= 0 || selection.putIfAbsent(id, i) != null) return Optional.empty();
        }
        var rows = new ArrayList<Threshold>();
        int lastIndex = -1;
        int highest = 0;
        for (long id : included) {
            Integer index = selection.get(id);
            if (index == null || index <= lastIndex) return Optional.empty();
            var job = comparison.jobs().get(index);
            List<SkillCheck> checks = job.skills().stream().filter(skill -> skill.skillId() == goal.skillId()).toList();
            if (checks.size() != 1) return Optional.empty();
            var check = checks.getFirst();
            if (check.importance() != RequirementType.REQUIRED || check.status() != Status.BELOW
                    || !Objects.equals(check.skillName(), goal.skillName())
                    || !Objects.equals(check.currentLevel(), goal.currentLevel())
                    || !validLevel(check.requiredLevel()) || check.requiredLevel() <= goal.currentLevel()
                    || check.requiredLevel() > goal.targetLevel()) {
                return Optional.empty();
            }
            rows.add(new Threshold(index, job.title(), job.company(), check.requiredLevel()));
            lastIndex = index;
            highest = Math.max(highest, check.requiredLevel());
        }
        // 目标一定取自受益岗位的真实门槛；异常时整组不展示，避免误把共同目标当作逐岗要求。
        if (highest != goal.targetLevel()) return Optional.empty();
        return Optional.of(new JobThresholdDetails(goal.currentLevel(), goal.targetLevel(), rows));
    }

    private static boolean validLevel(int level) {
        return level >= 1 && level <= 5;
    }
}
