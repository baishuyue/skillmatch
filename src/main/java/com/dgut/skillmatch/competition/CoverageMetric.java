package com.dgut.skillmatch.competition;

import com.dgut.skillmatch.model.JobSkill;

import java.util.List;
import java.util.function.LongToIntFunction;

/**
 * 岗位技能覆盖率(高级功能设计 §3.3 目标岗位覆盖 / §4.2 requiredCoverage):
 * 与推荐引擎 MatchEngine.weightedCoverage(A.2)完全同口径——
 * 学生等级 ≤0 记 0;否则 min(等级/要求等级, 1);按技能权重加权求平均。
 *
 * <p>独立成类(而非调用引擎包私有方法)是因为 competition 包无法访问
 * recommendation 包的包私有实现;口径必须与引擎一致(候选人池的覆盖率
 * 与推荐页是同一套数字),测试以黄金口径值(张三对 J01 = 8/8.5)锁定。
 */
public final class CoverageMetric {

    private CoverageMetric() {
    }

    /**
     * 必需技能加权覆盖率。levelOf 由调用方提供
     * (StudentProfile::levelOf 或同伴的等级快照),与引擎一致。
     */
    public static double requiredCoverage(List<JobSkill> required,
                                           LongToIntFunction levelOf) {
        if (required == null || required.isEmpty()) {
            return 0.0;
        }
        double weightedSum = 0.0;
        double weightSum = 0.0;
        for (JobSkill js : required) {
            weightedSum += coverageOf(js, levelOf) * js.weight().doubleValue();
            weightSum += js.weight().doubleValue();
        }
        return weightSum == 0.0 ? 0.0 : weightedSum / weightSum;
    }

    /** 单技能覆盖率:等级 ≤0 为 0,否则 min(等级/要求等级, 1)(与引擎 coverageOf 相同)。 */
    private static double coverageOf(JobSkill js, LongToIntFunction levelOf) {
        int level = levelOf.applyAsInt(js.skillId());
        if (level <= 0) {
            return 0.0;
        }
        return Math.min((double) level / js.minLevel(), 1.0);
    }
}