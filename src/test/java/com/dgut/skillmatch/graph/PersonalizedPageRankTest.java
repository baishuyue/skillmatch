package com.dgut.skillmatch.graph;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 个性化 PageRank 用例(P9 §3.3,设计 §5.2):
 * r(k+1) = (1−d)·p + d·W·r(k)。金标数值手推(d=0.85):
 * r(0)=p;先修链 A→B→C,p={A:1} → r(1)={A:0.15, B:0.85, C:0};
 * r(2)={A:0.15, B:0.1275, C:0.7225}。
 * 收敛(不动点)、确定性、环图收敛、空个人化 → 全零、归一化口径、affinity。
 */
class PersonalizedPageRankTest {

    private static final double D = 0.85;

    /** 先修链:A(1001) → B(1002) → C(1003)(出度和均为 1)。 */
    private static SkillGraph chainGraph() {
        return SkillGraph.builder()
                .addSkill(1001, "技能A").addSkill(1002, "技能B").addSkill(1003, "技能C")
                .addEdge(1001, 1002, RelationType.PREREQUISITE, 1.0)
                .addEdge(1002, 1003, RelationType.PREREQUISITE, 1.0)
                .build();
    }

    @Test
    @DisplayName("1 逐迭代金标:r(1) 与 r(2) 手推逐位一致(0.15 / 0.85 / 0 → 0.1275 / 0.7225)")
    void handDerivedIterationsMatchExactly() {
        SkillGraph chain = chainGraph();
        Map<Long, Double> p = Map.of(1001L, 1.0);
        // tolerance=0 关闭早停 → 恰好执行 maxIterations 次
        Map<Long, Double> r1 = PersonalizedPageRank.run(chain, p, D, 1, 0.0);
        assertEquals(0.15, r1.get(1001L), 1e-12, "r(1).A = (1−d)·p = 0.15");
        assertEquals(0.85, r1.get(1002L), 1e-12, "r(1).B = d·W·p 的 A→B = 0.85");
        assertEquals(0.0, r1.get(1003L), 1e-12, "r(1).C = 0(第一轮只到 B)");
        Map<Long, Double> r2 = PersonalizedPageRank.run(chain, p, D, 2, 0.0);
        assertEquals(0.15, r2.get(1001L), 1e-12, "r(2).A 稳定 0.15");
        assertEquals(0.1275, r2.get(1002L), 1e-12, "r(2).B = 0.85×0.15 = 0.1275");
        assertEquals(0.7225, r2.get(1003L), 1e-12, "r(2).C = 0.85×0.85 = 0.7225");
    }

    @Test
    @DisplayName("2 个人化向量归一化到 sum=1:p={A:3, B:1} → 0.75/0.25(金标手推)")
    void personalizationNormalizesToSumOne() {
        SkillGraph chain = chainGraph();
        Map<Long, Double> p = Map.of(1001L, 3.0, 1002L, 1.0);
        Map<Long, Double> r1 = PersonalizedPageRank.run(chain, p, D, 1, 0.0);
        // p' = {A:0.75, B:0.25};r(1).A = 0.15×0.75 = 0.1125
        assertEquals(0.1125, r1.get(1001L), 1e-12, "A 的个人化权重 3/4 归一化后再迭代");
        // r(1).B = 0.15×0.25 + 0.85×(0.75×1/出度和1) = 0.0375 + 0.6375 = 0.675
        assertEquals(0.675, r1.get(1002L), 1e-12, "B 同收先修扩散与自身个人化注回");
        // r(1).C = 0.85×(r(0).B=0.25 的 B→C 扩散) = 0.2125
        assertEquals(0.2125, r1.get(1003L), 1e-12, "C 只收 B 的先修扩散");
        // 图外技能不进个人化向量(不参与归一化):{A:1, 图外:5} 与 {A:1} 同口径
        Map<Long, Double> withForeign = new HashMap<>();
        withForeign.put(1001L, 1.0);
        withForeign.put(99999L, 5.0);
        Map<Long, Double> foreign1 = PersonalizedPageRank.run(chain, withForeign, D, 1, 0.0);
        Map<Long, Double> plainOne = PersonalizedPageRank.run(
                chain, Map.of(1001L, 1.0), D, 1, 0.0);
        assertEquals(plainOne.get(1001L), foreign1.get(1001L), 1e-12,
                "图外个人化权重被忽略 → 与 {A:1} 逐位一致(A)");
        assertEquals(plainOne.get(1002L), foreign1.get(1002L), 1e-12, "B 同口径");
        assertEquals(plainOne.get(1003L), foreign1.get(1003L), 1e-12, "C 同口径");
    }

    @Test
    @DisplayName("3 收敛:足够迭代后到达不动点(1000 与 5000 次结果一致)")
    void convergesToFixedPoint() {
        SkillGraph chain = chainGraph();
        Map<Long, Double> p = Map.of(1001L, 1.0);
        Map<Long, Double> r1000 = PersonalizedPageRank.run(chain, p, D, 1000, 0.0);
        Map<Long, Double> r5000 = PersonalizedPageRank.run(chain, p, D, 5000, 0.0);
        for (long id : chain.skillIds()) {
            assertEquals(r1000.get(id), r5000.get(id), 1e-12,
                    "技能 " + id + " 已收敛(几何收缩率 ≤ 0.85)");
        }
        // L1 收缩:早停口径下 50 次 + 1e-6 也会停在不动点附近
        Map<Long, Double> r50 = PersonalizedPageRank.run(chain, p, D, 50, 1e-6);
        for (long id : chain.skillIds()) {
            assertTrue(Math.abs(r50.get(id) - r5000.get(id)) < 1e-5,
                    "技能 " + id + " 默认配置(50 次/1e-6)已近收敛");
        }
    }

    @Test
    @DisplayName("4 确定性:同输入两次运行逐位一致(纯函数)")
    void deterministicAcrossRuns() {
        SkillGraph chain = chainGraph();
        Map<Long, Double> p = Map.of(1001L, 1.0, 1002L, 0.5);
        Map<Long, Double> first = PersonalizedPageRank.run(chain, p, D, 50, 1e-6);
        Map<Long, Double> second = PersonalizedPageRank.run(chain, p, D, 50, 1e-6);
        assertEquals(first, second, "邻接表插入序迭代 → 逐位一致");
    }

    @Test
    @DisplayName("5 环图收敛且确定:三角形相关环不发散、不卡死")
    void cyclesConvergeAndStayDeterministic() {
        SkillGraph triangle = SkillGraph.builder()
                .addSkill(2001, "环A").addSkill(2002, "环B").addSkill(2003, "环C")
                .addEdge(2001, 2002, RelationType.RELATED, 0.5)
                .addEdge(2002, 2003, RelationType.RELATED, 0.5)
                .addEdge(2003, 2001, RelationType.RELATED, 0.5)
                .build();
        Map<Long, Double> p = Map.of(2001L, 1.0);
        Map<Long, Double> first = PersonalizedPageRank.run(triangle, p, D, 5000, 0.0);
        Map<Long, Double> second = PersonalizedPageRank.run(triangle, p, D, 5000, 0.0);
        assertEquals(first, second, "环图上两次运行逐位一致");
        double sum = 0.0;
        for (double value : first.values()) {
            assertTrue(value >= 0.0 && Double.isFinite(value), "概率值非负且有限");
            sum += value;
        }
        assertTrue(sum > 0.0, "环上个人化注回非零总量");
        // 与早停口径也一致(在容差内)
        Map<Long, Double> r50 = PersonalizedPageRank.run(triangle, p, D, 50, 1e-6);
        for (long id : triangle.skillIds()) {
            assertTrue(Math.abs(r50.get(id) - first.get(id)) < 1e-5,
                    "技能 " + id + " 环图默认配置收敛");
        }
    }

    @Test
    @DisplayName("6 空个人化 → 全零分布(图内技能全量为键);负/零权重同样不计入")
    void emptyPersonalizationYieldsAllZeros() {
        SkillGraph chain = chainGraph();
        Map<Long, Double> zeros = PersonalizedPageRank.run(
                chain, Map.of(), D, 50, 1e-6);
        assertEquals(3, zeros.size(), "图内技能全量为键");
        for (double value : zeros.values()) {
            assertEquals(0.0, value, 0.0, "空个人化 → 全零");
        }
        // 负值/零值权重忽略(个人化只收正权重)
        Map<Long, Double> negative = new HashMap<>();
        negative.put(1001L, -2.0);
        negative.put(1002L, 0.0);
        Map<Long, Double> stillZero = PersonalizedPageRank.run(
                chain, negative, D, 50, 1e-6);
        for (double value : stillZero.values()) {
            assertEquals(0.0, value, 0.0, "全非正个人化 → 全零(§10.2 affinity 全零)");
        }
        // affinity 全零保持全零
        Map<Long, Double> affinity = PersonalizedPageRank.affinity(zeros);
        for (double value : affinity.values()) {
            assertEquals(0.0, value, 0.0);
        }
    }

    @Test
    @DisplayName("7 早停:L1 < tolerance 时立即停(超大容差 1 次即停)")
    void earlyStopOnL1Tolerance() {
        SkillGraph chain = chainGraph();
        Map<Long, Double> p = Map.of(1001L, 1.0);
        // L1(r(1)−r(0)) = 1.7 < 1e6 → 第 1 轮即停,与 maxIterations 无关
        Map<Long, Double> stopped = PersonalizedPageRank.run(
                chain, p, D, 50, 1e6);
        assertEquals(0.15, stopped.get(1001L), 1e-12, "1 次迭代即早停");
        assertEquals(0.85, stopped.get(1002L), 1e-12);
        assertEquals(0.0, stopped.get(1003L), 1e-12);
    }

    @Test
    @DisplayName("8 affinity = r/max(r):金标手推 + null 安全")
    void affinityNormalizesByMax() {
        Map<Long, Double> rank = Map.of(1001L, 0.15, 1002L, 0.85, 1003L, 0.0);
        Map<Long, Double> affinity = PersonalizedPageRank.affinity(rank);
        assertEquals(0.15 / 0.85, affinity.get(1001L), 1e-12, "0.15/0.85");
        assertEquals(1.0, affinity.get(1002L), 1e-12, "max 项 → 1");
        assertEquals(0.0, affinity.get(1003L), 1e-12, "0 项保持 0");
        // 全零 → 全零
        Map<Long, Double> allZero = Map.of(1001L, 0.0);
        assertEquals(0.0, PersonalizedPageRank.affinity(allZero).get(1001L), 0.0,
                "全零 → 全零(§5.2.3)");
    }

    @Test
    @DisplayName("9 多类型边计入归一化分母:A→B 同时有相关 0.6 与共现 0.5 → 扩散占比合计 1")
    void multiTypeEdgesShareOutSum() {
        SkillGraph graph = SkillGraph.builder()
                .addSkill(3001, "技能X").addSkill(3002, "技能Y")
                .addEdge(3001, 3002, RelationType.RELATED, 0.6)
                .addEdge(3001, 3002, RelationType.CO_OCCURS, 0.5)
                .build();
        Map<Long, Double> r1 = PersonalizedPageRank.run(
                graph, Map.of(3001L, 1.0), D, 1, 0.0);
        // 出度和 = 1.1;两条边扩散 0.85×(0.6+0.5)/1.1 = 0.85 → 与单边等效
        assertEquals(0.15, r1.get(3001L), 1e-12, "0.15");
        assertEquals(0.85, r1.get(3002L), 1e-12, "两条边合计扩散 = 0.85(分母 1.1)");
    }
}