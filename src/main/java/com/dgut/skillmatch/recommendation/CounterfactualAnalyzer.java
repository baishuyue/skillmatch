package com.dgut.skillmatch.recommendation;

import com.dgut.skillmatch.model.JobSkill;
import com.dgut.skillmatch.model.StudentSkill;
import com.dgut.skillmatch.util.JsonUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.ToDoubleFunction;

/**
 * 反事实解释(v2.1 与 v3.0 共用一份,P9 §3.1 #6 / 计划 §7.1.3):
 * 对每个差距技能 g(coverage < 0.8,含未掌握),令其等级 = 3 重算该岗位总分,
 * delta = 新总分 − 原总分,只保留 delta > 0。
 *
 * <ul>
 *   <li>纯计算:不改排序、不改库,只写进 match_results.explanation 的
 *       enhance.counterfactual;</li>
 *   <li>总分由调用方注入(v2.1 → MatchEngine.computeV21;v3.0 → GraphMatchEngine),
 *       引擎口径不同但流程一致 —— 重算而非线性近似(忠实度口径);</li>
 *   <li>确定性:同输入两次计算结果逐位一致。</li>
 * </ul>
 */
public final class CounterfactualAnalyzer {

    /** 目标等级口径(P9 决策):差距技能统一提升到 3 级(熟悉)。 */
    static final int TARGET_LEVEL = 3;

    /** 反事实条目(explanation JSON 结构的定序字段)。 */
    public record Item(String skill, int fromLevel, int toLevel,
                       double delta, double predictedScore) {

        /** 落进 enhance.counterfactual 的映射形式(LinkedHashMap 定序,JSON 键序稳定)。 */
        public Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("skill", skill);
            map.put("fromLevel", fromLevel);
            map.put("toLevel", toLevel);
            map.put("delta", delta);
            map.put("predictedScore", predictedScore);
            return map;
        }
    }

    private CounterfactualAnalyzer() {
    }

    /**
     * 对单岗位做反事实分析。
     *
     * @param profile     学生画像快照
     * @param requirement 岗位要求快照
     * @param totalScore  总分函数(profile → 总分),由调用方按引擎口径注入
     * @param topN        最多保留条数(P9:展示前 5)
     */
    public static List<Item> analyze(StudentProfile profile, JobRequirement requirement,
                                      ToDoubleFunction<StudentProfile> totalScore, int topN) {
        double base = totalScore.applyAsDouble(profile);
        List<Item> items = new ArrayList<>();
        // 差距技能:coverage < 0.8(与引擎 gapItems 同口径,含未掌握)。
        List<JobSkill> gaps = new ArrayList<>(requirement.skills());
        gaps.removeIf(js -> MatchEngine.coverageOf(profile, js) >= 0.8);
        // 按 weight×(1−coverage) 降序取差距最大的技能,与 gapItems 展示口径一致。
        gaps.sort((x, y) -> Double.compare(
                y.weight().doubleValue() * (1.0 - MatchEngine.coverageOf(profile, y)),
                x.weight().doubleValue() * (1.0 - MatchEngine.coverageOf(profile, x))));
        for (JobSkill gap : gaps) {
            if (items.size() >= topN) {
                break;
            }
            StudentProfile improved = withLevel(profile, gap.skillId(), TARGET_LEVEL);
            double next = totalScore.applyAsDouble(improved);
            double delta = round1(next - base);
            if (delta > 0.0) {
                items.add(new Item(gap.skillName(),
                        profileLevel(profile, gap.skillId()), TARGET_LEVEL, delta, round1(next)));
            }
        }
        // delta 相同保持稳定(原差距序),delta 不同按 delta 降序。
        items.sort((a, b) -> Double.compare(b.delta(), a.delta()));
        return items;
    }

    /** 序列化为 enhance.counterfactual 的 JSON 文本。 */
    public static String toJson(List<Item> items) {
        List<Map<String, Object>> maps = new ArrayList<>();
        for (Item item : items) {
            maps.add(item.toMap());
        }
        return JsonUtils.toJson(maps);
    }

    /** 学生当前等级(未掌握为 0)。 */
    private static int profileLevel(StudentProfile profile, long skillId) {
        return profile.levelOf(skillId);
    }

    /** 画像副本:指定技能等级改为 level(未掌握则补一行),其余字段逐位保留。 */
    static StudentProfile withLevel(StudentProfile p, long skillId, int level) {
        List<StudentSkill> skills = new ArrayList<>(p.skills().size() + 1);
        boolean replaced = false;
        for (StudentSkill s : p.skills()) {
            if (s.skillId() == skillId) {
                skills.add(new StudentSkill(s.studentId(), skillId, level, s.evidence()));
                replaced = true;
            } else {
                skills.add(s);
            }
        }
        if (!replaced) {
            skills.add(new StudentSkill(p.student().id(), skillId, level, null));
        }
        return new StudentProfile(p.student(), p.major(), List.copyOf(skills),
                p.projects(), p.experiences(), p.certificates(), p.preference());
    }

    private static double round1(double value) {
        return BigDecimal.valueOf(value).setScale(1, RoundingMode.HALF_UP).doubleValue();
    }
}