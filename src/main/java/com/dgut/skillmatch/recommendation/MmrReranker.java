package com.dgut.skillmatch.recommendation;

import com.dgut.skillmatch.model.MatchResult;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * MMR 多样性重排(v2.1,P9 §3.2;v4.0 复用同一实现):
 *
 * <pre>MMR = argmax [ 0.7×relevance − 0.3×max sim(j,k) ]</pre>
 *
 * <ul>
 *   <li>relevance = totalScore / 100(归一到 [0,1],与 sim 同量纲);</li>
 *   <li>sim = 岗位特征集(类别 / 城市 / 技能名集合)的 Jaccard 相似度;</li>
 *   <li>输入须已按排序口径排好(见 {@link MatchComparator});
 *       贪心首轮直接取分数 Top-1,故 <b>Top-1 恒不变</b>;</li>
 *   <li>只重排传入的整批(服务层只传 Top-N),不影响未入选岗位;</li>
 *   <li>纯函数、确定性:同输入同输出。</li>
 * </ul>
 * 重排不改变 total_score / 五维分 / confidence / match_level,
 * 只改变最终展示顺序(rank_no 由服务层按重排结果赋值)。
 */
public final class MmrReranker {

    /** relevance 与 sim 的混合系数(计划 §7.1.2:λ=0.7)。 */
    static final double LAMBDA = 0.7;

    private MmrReranker() {
    }

    /** 重排结果:最终展示顺序 + 每行的 MMR 前排名(1 基,写入 enhance.mmr.rankBeforeMmr)。 */
    public record Reranked(List<MatchResult> ordered, Map<Long, Integer> rankBeforeMmr,
                           boolean applied) {
    }

    /**
     * 对已排序的 Top-N 做 MMR 贪心重排;mmr 关闭或候选不足 2 个时原样返回(applied=false)。
     * requirements:jobId → 岗位要求(sim 计算需要类别/城市/技能);缺失的岗位按空特征集处理。
     */
    public static Reranked rerank(List<MatchResult> sortedByScore,
                                  Map<Long, JobRequirement> requirements,
                                  boolean mmrEnabled) {
        Map<Long, Integer> before = new LinkedHashMap<>();
        for (int i = 0; i < sortedByScore.size(); i++) {
            before.put(sortedByScore.get(i).jobId(), i + 1);
        }
        if (!mmrEnabled || sortedByScore.size() < 2) {
            return new Reranked(List.copyOf(sortedByScore), before, false);
        }

        Map<Long, Set<String>> features = new HashMap<>();
        for (MatchResult r : sortedByScore) {
            features.put(r.jobId(), featureSet(requirements.get(r.jobId())));
        }

        List<MatchResult> remaining = new ArrayList<>(sortedByScore);
        List<MatchResult> selected = new ArrayList<>(sortedByScore.size());
        // 首个 = 分数第一名(Top-1 不变的保证)。
        selected.add(remaining.remove(0));
        while (!remaining.isEmpty()) {
            int bestIdx = 0;
            double bestScore = Double.NEGATIVE_INFINITY;
            for (int i = 0; i < remaining.size(); i++) {
                MatchResult candidate = remaining.get(i);
                double score = LAMBDA * relevance(candidate)
                        - (1.0 - LAMBDA) * maxSim(candidate.jobId(), selected, features);
                // 平分取先出现者(稳定、确定)。
                if (score > bestScore) {
                    bestScore = score;
                    bestIdx = i;
                }
            }
            selected.add(remaining.remove(bestIdx));
        }
        return new Reranked(selected, before, true);
    }

    /** relevance = totalScore / 100(归一 [0,1])。 */
    static double relevance(MatchResult r) {
        return r.totalScore().doubleValue() / 100.0;
    }

    /** 已选集合中与 j 的最大 Jaccard 相似度(空集 → 0)。 */
    static double maxSim(long jobId, List<MatchResult> selected, Map<Long, Set<String>> features) {
        double max = 0.0;
        Set<String> a = features.get(jobId);
        for (MatchResult k : selected) {
            Set<String> b = features.get(k.jobId());
            double sim = jaccard(a, b);
            if (sim > max) {
                max = sim;
            }
        }
        return max;
    }

    static double jaccard(Set<String> a, Set<String> b) {
        if (a == null || b == null || a.isEmpty() || b.isEmpty()) {
            return 0.0;
        }
        Set<String> union = new HashSet<>(a);
        union.addAll(b);
        Set<String> inter = new HashSet<>(a);
        inter.retainAll(b);
        return union.isEmpty() ? 0.0 : (double) inter.size() / union.size();
    }

    /** 岗位特征集:类别、城市(小写)、技能名(归一化)。 */
    static Set<String> featureSet(JobRequirement requirement) {
        Set<String> set = new HashSet<>();
        if (requirement == null) {
            return set;
        }
        set.add("cat:" + requirement.job().categoryId());
        String city = requirement.job().city();
        if (city != null && !city.isBlank()) {
            set.add("city:" + city.trim().toLowerCase());
        }
        for (var js : requirement.skills()) {
            String name = SkillNormalizer.normalizeSkill(js.skillName());
            if (name != null && !name.isBlank()) {
                set.add("skill:" + name);
            }
        }
        return set;
    }

    /** Diversity@K(测试与评估口径):前 K 位中不同岗位类别的占比(0-1)。 */
    public static double categoryDiversityAtK(List<MatchResult> ordered,
                                                Map<Long, JobRequirement> requirements, int k) {
        int n = Math.min(k, ordered.size());
        if (n == 0) {
            return 0.0;
        }
        Set<String> categories = new HashSet<>();
        for (int i = 0; i < n; i++) {
            JobRequirement r = requirements.get(ordered.get(i).jobId());
            if (r != null) {
                categories.add("cat:" + r.job().categoryId());
            }
        }
        return (double) categories.size() / n;
    }
}