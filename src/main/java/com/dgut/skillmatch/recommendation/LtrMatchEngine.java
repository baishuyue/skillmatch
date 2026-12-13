package com.dgut.skillmatch.recommendation;

import com.dgut.skillmatch.ltr.FeatureExtractor;
import com.dgut.skillmatch.ltr.FeatureSchema;
import com.dgut.skillmatch.ltr.FeatureVector;
import com.dgut.skillmatch.ltr.LtrModel;
import com.dgut.skillmatch.model.MatchLevel;
import com.dgut.skillmatch.model.MatchResult;
import com.dgut.skillmatch.util.JsonUtils;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * v4.0 在线推理引擎(设计 §9.2):35 维特征 → Pairwise LR 原始分 →
 * Platt 校准概率 → 折算 0-100 展示分。五维分仅作规则分解参考,
 * 总分以校准概率×100 为准(解释文本会写明,避免"五维相加≠总分"的误读)。
 *
 * <p>解释(设计 §8.1):线性模型贡献 contribution_i = w_i × x_i,
 * 取正向/负向 Top 5;反事实通过 {@link #totalScoreOf} 真实重算特征(非近似)。
 *
 * <p>纯函数:模型与特征快照注入,同输入同输出。
 */
public final class LtrMatchEngine {

    private final LtrModel model;
    private final FeatureExtractor extractor;

    public LtrMatchEngine(LtrModel model, FeatureExtractor extractor) {
        this.model = model;
        this.extractor = extractor;
    }

    /** 单岗位完整结果:五维沿用 v2.0 规则分解(展示参考),总分 = 100×校准概率。 */
    public MatchResult compute(long runId, long studentId,
                               StudentProfile profile, JobRequirement requirement) {
        MatchResult base = MatchEngine.compute(runId, studentId, profile, requirement);
        FeatureVector x = extractor.extract(profile, requirement);
        double raw = model.score(x);
        double probability = model.probability(raw);
        double total = MatchEngine.round1(100.0 * probability);
        MatchLevel level = MatchLevel.fromScore(total);

        Map<String, Object> explanation = new LinkedHashMap<>(JsonUtils.readMap(base.explanationJson()));
        explanation.put("ltrSummary", "v4.0 学习排序:LTR 原始分 "
                + format(raw) + ",校准相关概率 " + format(probability)
                + ",折算总分 " + MatchLevel.formatScore(total)
                + "(五维分为规则分解参考,不等同于总分)");
        explanation.put("featureAttribution", attribution(x, 5));
        return new MatchResult(runId, studentId, requirement.job().id(),
                MatchEngine.dec1(total), base.skillScore(), base.preferenceScore(),
                base.backgroundScore(), base.experienceScore(), base.potentialScore(),
                base.confidence(), level, base.strengthsJson(), base.gapsJson(),
                JsonUtils.toJson(explanation));
    }

    /** 总分函数(反事实注入点):提升技能等级后<b>重新提取特征</b>再打分。 */
    public double totalScoreOf(StudentProfile profile, JobRequirement requirement) {
        return 100.0 * model.probability(model.score(extractor.extract(profile, requirement)));
    }

    /**
     * 反事实需要重算技能图信号：原画像的 extractor 只适用于本次运行的基础分。
     * 图谱关闭时维持原有空亲和度；不重新读取数据、不改变候选集。
     */
    public List<CounterfactualAnalyzer.Item> counterfactuals(StudentProfile profile,
                                                             JobRequirement requirement,
                                                             GraphMatchEngine graph,
                                                             int limit) {
        return CounterfactualAnalyzer.analyze(profile, requirement, changed -> {
            if (changed == profile || graph == null) {
                return totalScoreOf(changed, requirement);
            }
            FeatureExtractor refreshed = extractor.withAffinity(graph.affinity(changed));
            return 100.0 * model.probability(model.score(refreshed.extract(changed, requirement)));
        }, limit);
    }

    /** 原始分与校准概率(enhance.ltr 用)。 */
    public Score scoreOf(StudentProfile profile, JobRequirement requirement) {
        FeatureVector x = extractor.extract(profile, requirement);
        double raw = model.score(x);
        return new Score(raw, model.probability(raw), attribution(x, 5));
    }

    /** 打分快照:原始分 / 校准概率 / 特征归因。 */
    public record Score(double rawScore, double probability, List<Map<String, Object>> topFeatures) {
    }

    /** 线性归因:contribution = w_i × x_i,按贡献绝对值取前 k 条。 */
    public List<Map<String, Object>> attribution(FeatureVector x, int topK) {
        double[] weights = model.weights();
        List<Map<String, Object>> items = new ArrayList<>(FeatureSchema.SIZE);
        for (int i = 0; i < FeatureSchema.SIZE; i++) {
            double contribution = weights[i] * x.get(i);
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("feature", FeatureSchema.NAMES.get(i));
            item.put("value", round4(x.get(i)));
            item.put("weight", round4(weights[i]));
            item.put("contribution", round4(contribution));
            items.add(item);
        }
        items.sort(Comparator.comparingDouble(
                (Map<String, Object> m) -> -Math.abs((double) m.get("contribution"))));
        return List.copyOf(items.subList(0, Math.min(topK, items.size())));
    }

    public LtrModel model() {
        return model;
    }

    private static double round4(double value) {
        return Math.round(value * 10000.0) / 10000.0;
    }

    private static String format(double value) {
        return String.format(java.util.Locale.ROOT, "%.4f", value);
    }
}
