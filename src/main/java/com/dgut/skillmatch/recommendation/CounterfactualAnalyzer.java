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
 * 对每个尚未达到要求的技能，以该项升级后的画像重算总分；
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

    /** 首个学习里程碑为 3 级；达到该级别后再模拟向上一级。 */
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
        if (topN <= 0) {
            return List.of();
        }
        double base = round1(totalScore.applyAsDouble(profile));
        List<Item> items = new ArrayList<>();
        List<JobSkill> gaps = new ArrayList<>(requirement.skills());
        gaps.removeIf(js -> profile.levelOf(js.skillId()) >= js.minLevel());
        // 按 weight×(1−coverage) 降序取差距最大的技能,与 gapItems 展示口径一致。
        gaps.sort((x, y) -> Double.compare(
                y.weight().doubleValue() * (1.0 - MatchEngine.coverageOf(profile, y)),
                x.weight().doubleValue() * (1.0 - MatchEngine.coverageOf(profile, x))));
        for (JobSkill gap : gaps) {
            int current = profile.levelOf(gap.skillId());
            int target = Math.max(TARGET_LEVEL, current + 1);
            StudentProfile improved = withLevel(profile, gap.skillId(), target);
            // 两次展示分各自取整后再求差，避免显示为 +0.1 但两次分数相同。
            double next = round1(totalScore.applyAsDouble(improved));
            double delta = round1(next - base);
            if (delta > 0.0) {
                items.add(new Item(gap.skillName(), current, target, delta, next));
            }
        }
        // delta 相同保持稳定(原差距序),delta 不同按 delta 降序。
        items.sort((a, b) -> Double.compare(b.delta(), a.delta()));
        // 必须先对所有差距重算增益再截断：权重最大的缺口不一定是得分增益最大的缺口。
        return List.copyOf(items.subList(0, Math.min(items.size(), topN)));
    }

    /** 序列化为 enhance.counterfactual 的 JSON 文本。 */
    public static String toJson(List<Item> items) {
        List<Map<String, Object>> maps = new ArrayList<>();
        for (Item item : items) {
            maps.add(item.toMap());
        }
        return JsonUtils.toJson(maps);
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