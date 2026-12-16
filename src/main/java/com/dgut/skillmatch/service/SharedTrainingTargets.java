package com.dgut.skillmatch.service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 只比较明确的必需技能差距；调用方决定哪些岗位参与本次计算。 */
final class SharedTrainingTargets {
    private SharedTrainingTargets() {}

    record Gap(long jobId, long skillId, String skillName, Integer currentLevel, int requiredLevel) {}

    record Goal(long skillId, String skillName, int currentLevel, int targetLevel, List<Long> jobIds) {
        Goal {
            jobIds = List.copyOf(jobIds);
        }

        private int delta() { return targetLevel - currentLevel; }
    }

    static List<Goal> select(List<Gap> gaps) {
        // 同一技能、同一岗位只算一次。重复项更新门槛，但不改变岗位首次出现的位置。
        Map<Long, Map<Long, Gap>> bySkill = new HashMap<>();
        for (Gap gap : gaps) {
            bySkill.computeIfAbsent(gap.skillId(), ignored -> new LinkedHashMap<>()).put(gap.jobId(), gap);
        }
        var best = new ArrayList<Goal>();
        for (var required : bySkill.values()) {
            Gap first = required.values().iterator().next();
            // 只有跨过新门槛才会增加受益岗位数。每个技能先选一个最优目标，再跨技能排序。
            required.values().stream().map(Gap::requiredLevel).distinct().map(target -> {
                List<Long> ids = required.values().stream()
                        .filter(gap -> gap.requiredLevel() <= target)
                        .map(Gap::jobId).toList();
                return new Goal(first.skillId(), first.skillName(), first.currentLevel(), target, ids);
            }).filter(goal -> goal.jobIds().size() >= 2).min(SharedTrainingTargets::priority).ifPresent(best::add);
        }
        return best.stream().sorted(SharedTrainingTargets::priority).limit(3).toList();
    }

    /** 使用交叉乘法精确比较 B/Δ，平局依次按受益岗位数、等级跨度、技能编号。 */
    private static int priority(Goal a, Goal b) {
        int order = Integer.compare(b.jobIds().size() * a.delta(), a.jobIds().size() * b.delta());
        if (order == 0) order = Integer.compare(b.jobIds().size(), a.jobIds().size());
        if (order == 0) order = Integer.compare(a.delta(), b.delta());
        if (order == 0) order = Long.compare(a.skillId(), b.skillId());
        return order;
    }
}
