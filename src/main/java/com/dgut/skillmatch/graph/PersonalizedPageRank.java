package com.dgut.skillmatch.graph;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * 个性化 PageRank(v3.0 图谱覆盖度,设计 §5.2):
 *
 * <pre>r(k+1) = (1−d)·p + d·W·r(k)</pre>
 *
 * <p>W 为技能图出边权重按出度和归一的列随机矩阵(无向边已双向展开)。
 * 个人化向量 p 先归一化到 sum=1(空/全零/全负 → 返回全零分布,
 * affinity 全零,§10.2);早停:L1(r(k+1)−r(k)) &lt; tolerance,
 * 或满 maxIterations 次。纯函数,邻接表按插入序迭代 → 确定性。</p>
 *
 * <p>affinity = r / max(r)(全零保持全零,§5.2.3),供图谱覆盖率取值。</p>
 */
public final class PersonalizedPageRank {

    private PersonalizedPageRank() {
    }

    /**
     * 跑个性化 PageRank。
     *
     * @param graph           技能图(就绪与否均可算,引擎自行判定回退)
     * @param personalization 技能 → 个人化权重(负值/零值/图外技能忽略)
     * @param damping         阻尼系数 d(配置 graph.ppr.damping,默认 0.85)
     * @param maxIterations   迭代上限(graph.ppr.max_iterations,默认 50)
     * @param tolerance       L1 早停阈值(graph.ppr.tolerance,默认 1e-6;≤ 0 关闭早停)
     * @return rank 分布(技能 id → rank 值;图内技能全量为键)
     */
    public static Map<Long, Double> run(SkillGraph graph, Map<Long, Double> personalization,
                                        double damping, int maxIterations, double tolerance) {
        Set<Long> ids = graph.skillIds();
        // 个人化向量:只收图内正权重,再归一化到 sum=1
        Map<Long, Double> positive = new HashMap<>();
        for (Map.Entry<Long, Double> entry : personalization.entrySet()) {
            Double value = entry.getValue();
            if (value != null && value > 0.0 && ids.contains(entry.getKey())) {
                positive.put(entry.getKey(), value);
            }
        }
        double sum = 0.0;
        for (double value : positive.values()) {
            sum += value;
        }
        Map<Long, Double> p = new HashMap<>();
        if (sum <= 0.0) {
            // 空/全零/全负个人化 → 全零分布(affinity 全零)
            for (long id : ids) {
                p.put(id, 0.0);
            }
            return p;
        }
        for (Map.Entry<Long, Double> entry : positive.entrySet()) {
            p.put(entry.getKey(), entry.getValue() / sum);
        }
        // r(0) = p;迭代 r(k+1) = (1−d)·p + d·W·r(k)
        Map<Long, Double> r = new HashMap<>(p);
        for (int k = 0; k < maxIterations; k++) {
            Map<Long, Double> next = new HashMap<>();
            for (long id : ids) {
                next.put(id, 0.0);
            }
            // d · W · r:每个节点的出边按权重占比扩散
            for (long u : ids) {
                double ru = r.getOrDefault(u, 0.0);
                if (ru == 0.0) {
                    continue;
                }
                double outSum = 0.0;
                for (GraphEdge edge : graph.outgoing(u)) {
                    outSum += edge.weight();
                }
                if (outSum <= 0.0) {
                    continue;
                }
                for (GraphEdge edge : graph.outgoing(u)) {
                    next.merge(edge.toSkillId(), damping * ru * edge.weight() / outSum,
                            Double::sum);
                }
            }
            // (1−d) · p
            for (Map.Entry<Long, Double> entry : p.entrySet()) {
                next.merge(entry.getKey(), (1.0 - damping) * entry.getValue(), Double::sum);
            }
            // L1 早停
            double l1 = 0.0;
            for (long id : ids) {
                l1 += Math.abs(next.get(id) - r.getOrDefault(id, 0.0));
            }
            r = next;
            if (l1 < tolerance) {
                break;
            }
        }
        return r;
    }

    /** affinity = r / max(r)(全零 → 全零;§5.2.3)。 */
    public static Map<Long, Double> affinity(Map<Long, Double> rank) {
        double max = 0.0;
        for (Double value : rank.values()) {
            if (value != null && value > max) {
                max = value;
            }
        }
        Map<Long, Double> out = new HashMap<>();
        for (Map.Entry<Long, Double> entry : rank.entrySet()) {
            double value = entry.getValue() == null ? 0.0 : entry.getValue();
            out.put(entry.getKey(), max <= 0.0 ? 0.0 : value / max);
        }
        return out;
    }
}