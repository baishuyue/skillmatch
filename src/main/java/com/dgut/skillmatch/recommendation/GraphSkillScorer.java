package com.dgut.skillmatch.recommendation;

import com.dgut.skillmatch.model.JobSkill;

import java.util.List;
import java.util.Map;

/**
 * v3.0 技能分拆解器(P9 §3.3,设计 §5.2.4/§5.3/§5.4):
 * 精确覆盖(exact,与 v2.0 同式)+ 图谱覆盖(graph,亲和度加权)混合成技能分 ——
 *
 * <pre>
 * skillScore = 45×((1−graphWeight)×exactCoverage + graphWeight×graphCoverage)
 *            − 5×(1 − requiredCoverage)          // 下限 0(设计 §5.4)
 * graphConfidence = graphCoverage / max(exactCoverage, 0.01)  // 解释用,可 &gt; 1
 * </pre>
 *
 * <p>纯函数:亲和度由调用方注入({@link GraphMatchEngine} 用 PPR 产出;
 * 单元测试直接注入手工亲和度,金标数值手推实证 —— 防公式丢负号/丢括号,P9 §7)。
 * 岗位无优先技能时优先覆盖(精确与图谱两口径)都取必需值(设计 §5.2.4)。
 */
public final class GraphSkillScorer {

    /** v3.0 缺口惩罚系数(设计 §5.4:固定 5,最多扣 5 分;与 v2.1 可配置系数不同口径)。 */
    static final double GAP_PENALTY = 5.0;

    /** 技能分拆解(exact/graph 两口径覆盖率 + 技能分;enhance.graph 数据源)。 */
    public record SkillBreakdown(double exactCoverage, double requiredCoverage,
                                 double preferredCoverage, double graphCoverage,
                                 double graphConfidence, double skillScore) {
    }

    private GraphSkillScorer() {
    }

    /**
     * 拆解单岗位技能分。
     *
     * @param profile      学生画像快照
     * @param requirement  岗位要求快照
     * @param affinity     技能亲和度(r/max(r) 归一化;键 = 图内技能 id,缺省按 0)
     * @param graphWeight  图谱权重(默认 0.3;精确覆盖权重 = 1 − graphWeight)
     */
    public static SkillBreakdown breakdown(StudentProfile profile, JobRequirement requirement,
                                            Map<Long, Double> affinity, double graphWeight) {
        List<JobSkill> required = requirement.requiredSkills();
        List<JobSkill> preferred = requirement.preferredSkills();
        double reqCov = MatchEngine.weightedCoverage(profile, required);
        double prefCov = preferred.isEmpty() ? reqCov
                : MatchEngine.weightedCoverage(profile, preferred);
        double exact = 0.75 * reqCov + 0.25 * prefCov;

        double graphReq = affinityCoverage(affinity, required);
        double graphPref = preferred.isEmpty() ? graphReq
                : affinityCoverage(affinity, preferred);
        double graphCoverage = 0.75 * graphReq + 0.25 * graphPref;

        double raw = 45.0 * ((1.0 - graphWeight) * exact + graphWeight * graphCoverage);
        double penalty = GAP_PENALTY * (1.0 - reqCov);
        double skillScore = Math.max(0.0, raw - penalty);

        return new SkillBreakdown(exact, reqCov, prefCov, graphCoverage,
                graphCoverage / Math.max(exact, 0.01), skillScore);
    }

    /**
     * 图谱口径覆盖率(设计 §5.2.4):Σ weight×affinity / Σ weight
     * (亲和度纯值聚合,不与精确覆盖逐技能混合);无技能要求 → 0。
     */
    private static double affinityCoverage(Map<Long, Double> affinity, List<JobSkill> skills) {
        if (skills.isEmpty()) {
            return 0.0;
        }
        double weighted = 0.0;
        double total = 0.0;
        for (JobSkill js : skills) {
            double weight = js.weight().doubleValue();
            weighted += weight * affinity.getOrDefault(js.skillId(), 0.0);
            total += weight;
        }
        return total == 0.0 ? 0.0 : weighted / total;
    }
}