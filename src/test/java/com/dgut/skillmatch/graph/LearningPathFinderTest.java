package com.dgut.skillmatch.graph;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 学习路径查找用例(P9 §3.3,设计 §5.9):多源 Dijkstra 最短路径 +
 * 单边代价 1 + hours(目标技能)/100 + 组合口径(去重合并 / ≤3 跳可补齐证据 /
 * 超跳直接系统学习 / 4-6 步上下限)。金标数值手推(默认工时 8 → 边代价 1.08)。
 */
class LearningPathFinderTest {

    /** 先修链:技能1(1001) → 技能2(1002) → 技能3(1003)。 */
    private static SkillGraph chainGraph() {
        return SkillGraph.builder()
                .addSkill(1001, "技能A").addSkill(1002, "技能B").addSkill(1003, "技能C")
                .addEdge(1001, 1002, RelationType.PREREQUISITE, 1.0)
                .addEdge(1002, 1003, RelationType.PREREQUISITE, 1.0)
                .build();
    }

    // ------------------------------------------------------------ 最短路径

    @Test
    @DisplayName("1 先修链最短路:sources={A} 到 C → [A,B,C],代价 1.08+1.08 = 2.16")
    void shortestChainPathAndCost() {
        SkillGraph chain = chainGraph();
        LearningPathFinder.Path path = LearningPathFinder.shortestPath(
                chain, Set.of(1001L), 1003, Map.of());
        assertEquals(List.of(1001L, 1002L, 1003L), path.skillIds(),
                "路径含首尾、按学习顺序(A → B → C)");
        assertEquals(2.16, path.cost(), 1e-9, "两条边 × (1 + 8/100) = 2.16");
    }

    @Test
    @DisplayName("2 工时进代价:目标技能 12h → 边代价 1.12;中转 16h → 1.16")
    void hoursAffectEdgeCost() {
        SkillGraph chain = chainGraph();
        // 边 A→B 的代价取决于目标技能 B 的工时:1 + 16/100 = 1.16;B→C 默认 8 → 1.08
        LearningPathFinder.Path path = LearningPathFinder.shortestPath(
                chain, Set.of(1001L), 1003, Map.of(1002L, 16));
        assertEquals(2.24, path.cost(), 1e-9, "1.16 + 1.08 = 2.24(代价按目标技能工时算)");
        assertEquals(2.16, LearningPathFinder.shortestPath(
                        chain, Set.of(1001L), 1003, Map.of()).cost(), 1e-9,
                "对照:无资源技能默认 8h → 2.16(前置自检)");
    }

    @Test
    @DisplayName("3 松弛择优:两条中转路线 → 选代价小的(via D 4h 优于 via E 16h)")
    void relaxationPicksCheaperBranch() {
        SkillGraph graph = SkillGraph.builder()
                .addSkill(1001, "起点").addSkill(4001, "技能D").addSkill(4003, "技能E")
                .addSkill(4002, "目标")
                .addEdge(1001, 4001, RelationType.PREREQUISITE, 1.0)
                .addEdge(4001, 4002, RelationType.PREREQUISITE, 1.0)
                .addEdge(1001, 4003, RelationType.PREREQUISITE, 1.0)
                .addEdge(4003, 4002, RelationType.PREREQUISITE, 1.0)
                .build();
        // via D:1.04 + 1.08 = 2.12;via E:1.16 + 1.08 = 2.24 → 选 D
        LearningPathFinder.Path path = LearningPathFinder.shortestPath(
                graph, Set.of(1001L), 4002, Map.of(4001L, 4, 4003L, 16));
        assertEquals(List.of(1001L, 4001L, 4002L), path.skillIds(),
                "Dijkstra 选代价小的中转([起点, D, 目标] 而非 [起点, E, 目标])");
        assertEquals(2.12, path.cost(), 1e-9, "1.04 + 1.08 = 2.12");
    }

    @Test
    @DisplayName("4 不可达 → 空路径 + 无穷代价;目标本身已掌握(源口径)→ 零跳")
    void unreachableTargetYieldsEmptyPath() {
        SkillGraph isolated = SkillGraph.builder()
                .addSkill(1001, "技能A").addSkill(5002, "孤岛").build();
        LearningPathFinder.Path none = LearningPathFinder.shortestPath(
                isolated, Set.of(1001L), 5002, Map.of());
        assertTrue(none.skillIds().isEmpty(), "无路径 → 空列表");
        assertTrue(Double.isInfinite(none.cost()), "无路径 → 代价 +∞(§10.2 直接推荐目标)");
        // 目标本身在源集(如 level=2 的差距技能)→ 零跳路径 [target]
        LearningPathFinder.Path zero = LearningPathFinder.shortestPath(
                isolated, Set.of(5002L), 5002, Map.of());
        assertEquals(List.of(5002L), zero.skillIds(), "target 已在源集 → 零跳路径");
        assertEquals(0.0, zero.cost(), 1e-9);
        // 图外目标 → 空路径(防御)
        LearningPathFinder.Path foreign = LearningPathFinder.shortestPath(
                isolated, Set.of(1001L), 99999L, Map.of());
        assertTrue(foreign.skillIds().isEmpty(), "图外目标 → 空路径");
    }

    @Test
    @DisplayName("5 环图不发散不卡死:先修环 + 出口,仍给出最短路(3 跳 3.24)")
    void cyclesTerminateAndFindPath() {
        SkillGraph graph = SkillGraph.builder()
                .addSkill(6001, "环A").addSkill(6002, "环B").addSkill(6003, "环C")
                .addSkill(6004, "出口")
                .addEdge(6001, 6002, RelationType.PREREQUISITE, 1.0)
                .addEdge(6002, 6003, RelationType.PREREQUISITE, 1.0)
                .addEdge(6003, 6001, RelationType.PREREQUISITE, 1.0)
                .addEdge(6003, 6004, RelationType.PREREQUISITE, 1.0)
                .build();
        LearningPathFinder.Path path = LearningPathFinder.shortestPath(
                graph, Set.of(6001L), 6004, Map.of());
        assertEquals(List.of(6001L, 6002L, 6003L, 6004L), path.skillIds(),
                "环 + 出口 → 出口路径(A → B → C → 出口)");
        assertEquals(3.24, path.cost(), 1e-9, "3 条边 × 1.08 = 3.24");
        // 环回边不改变距离(6003 → 6001 的代价 1.08 > 0 不更新)
        assertTrue(path.cost() < 4.0, "最短路不受回边影响(不绕环)");
    }

    // ------------------------------------------------------------ 组合路径

    @Test
    @DisplayName("6 组合路径:路径节点成步(已掌握跳过、目标保留),带资源与工时")
    void buildPathTurnsPathIntoSteps() {
        SkillGraph chain = chainGraph();
        List<LearningPathFinder.Step> steps = LearningPathFinder.buildPath(
                chain, Set.of(1001L), List.of(1003L),
                Map.of(1002L, "B 资源", 1003L, "C 资源"),
                Map.of(1002L, 12, 1003L, 16),
                List.of());
        assertEquals(2, steps.size(), "A(已掌握)跳过 → 步骤 = [B, C]");
        assertEquals(1002L, steps.get(0).skillId(), "B 先学(路径顺序)");
        assertEquals("B 资源", steps.get(0).resource());
        assertEquals(12, steps.get(0).hours());
        assertEquals(1003L, steps.get(1).skillId(), "C 后学(目标本身保留)");
        assertEquals("C 资源", steps.get(1).resource());
        assertEquals(16, steps.get(1).hours());
        // 无资源技能 → 默认 8 小时、资源为 null
        List<LearningPathFinder.Step> noResource = LearningPathFinder.buildPath(
                chain, Set.of(1001L), List.of(1003L), Map.of(), Map.of(), List.of());
        assertEquals(LearningPathFinder.DEFAULT_HOURS, noResource.get(1).hours(),
                "无资源技能默认 8h");
        assertTrue(noResource.get(1).resource() == null, "资源可缺省(null)");
    }

    @Test
    @DisplayName("7 不足 4 步 → 补优势巩固步骤;差距本身已掌握(level≥2)也保留成步")
    void padsWithStrengthsAndKeepsSourceGaps() {
        SkillGraph graph = SkillGraph.builder()
                .addSkill(1001, "技能A").addSkill(1002, "技能B").addSkill(1003, "技能C")
                .addSkill(1004, "技能D")
                .addEdge(1001, 1002, RelationType.PREREQUISITE, 1.0)
                .addEdge(1002, 1003, RelationType.PREREQUISITE, 1.0)
                .build();
        // 差距1 = B(未掌握),差距2 = C(本身 level≥2 在源集,零跳路径)
        List<LearningPathFinder.Step> steps = LearningPathFinder.buildPath(
                graph, Set.of(1001L, 1003L), List.of(1002L, 1003L),
                Map.of(), Map.of(), List.of());
        assertEquals(List.of(1002L, 1003L),
                steps.stream().map(LearningPathFinder.Step::skillId).toList(),
                "差距 B 走路径 [A,B](A 跳过);差距 C 已在源集仍保留成步(零跳)");
        // 补到 4 步:优势技能按优先序追加(1 基口径)
        List<LearningPathFinder.Step> padded = LearningPathFinder.buildPath(
                graph, Set.of(1001L), List.of(1003L), Map.of(), Map.of(),
                List.of(1001L, 1004L));
        assertEquals(List.of(1002L, 1003L, 1001L, 1004L),
                padded.stream().map(LearningPathFinder.Step::skillId).toList(),
                "[B, C] 不足 4 步 → 补优势 A(巩固)与 D → 4 步");
        assertEquals(LearningPathFinder.MIN_STEPS, padded.size(), "步数下限口径 4");
    }

    @Test
    @DisplayName("8 超 6 步截断(按差距优先序);超过 3 跳的路径 → 直接系统学习单步")
    void capsAtSixAndLongPathBecomesDirectStudy() {
        // 8 个孤岛差距技能全部无路径 → 每个直接系统学习(单步),但截断到 6
        SkillGraph.Builder builder = SkillGraph.builder();
        builder.addSkill(1001, "技能A");
        for (long id : new long[]{5001, 5002, 5003, 5004, 5005, 5006, 5007, 5008}) {
            builder.addSkill(id, "孤岛" + id);
        }
        SkillGraph islands = builder.build();
        List<LearningPathFinder.Step> capped = LearningPathFinder.buildPath(
                islands, Set.of(1001L),
                List.of(5001L, 5002L, 5003L, 5004L, 5005L, 5006L, 5007L, 5008L),
                Map.of(), Map.of(), List.of());
        assertEquals(LearningPathFinder.MAX_STEPS, capped.size(), "步数上限 6");
        assertEquals(List.of(5001L, 5002L, 5003L, 5004L, 5005L, 5006L),
                capped.stream().map(LearningPathFinder.Step::skillId).toList(),
                "按差距优先序截断(前 6 个)");

        // 路径 4 跳(>3)→ 该技能直接系统学习(单步)
        SkillGraph.Builder longBuilder = SkillGraph.builder();
        longBuilder.addSkill(1001, "技能A").addSkill(1002, "技能B")
                .addSkill(1003, "技能C").addSkill(1004, "技能D").addSkill(1005, "技能E");
        longBuilder.addEdge(1001, 1002, RelationType.PREREQUISITE, 1.0);
        longBuilder.addEdge(1002, 1003, RelationType.PREREQUISITE, 1.0);
        longBuilder.addEdge(1003, 1004, RelationType.PREREQUISITE, 1.0);
        longBuilder.addEdge(1004, 1005, RelationType.PREREQUISITE, 1.0);
        SkillGraph longChain = longBuilder.build();
        List<LearningPathFinder.Step> direct = LearningPathFinder.buildPath(
                longChain, Set.of(1001L), List.of(1005L),
                Map.of(1005L, "E 资源"), Map.of(), List.of());
        assertEquals(1, direct.size(), "路径 4 跳 > 3 → 不作可补齐证据,单步直接学目标");
        assertEquals(1005L, direct.get(0).skillId());
        assertEquals("E 资源", direct.get(0).resource(), "直接学习步骤携带目标资源");
        // 对照:3 跳(≤3)路径正常展开成步
        List<LearningPathFinder.Step> evidence = LearningPathFinder.buildPath(
                longChain, Set.of(1001L), List.of(1004L), Map.of(), Map.of(), List.of());
        assertEquals(List.of(1002L, 1003L, 1004L),
                evidence.stream().map(LearningPathFinder.Step::skillId).toList(),
                "3 跳路径(≤3)按路径顺序成步(A 跳过)");
    }

    @Test
    @DisplayName("9 无差距 → 空;源集空 → 全部直接系统学习;步骤上限常量口径")
    void emptyInputsAndConstants() {
        SkillGraph chain = chainGraph();
        assertEquals(List.of(), LearningPathFinder.buildPath(
                chain, Set.of(1001L), List.of(), Map.of(), Map.of(), List.of()),
                "无差距技能 → 空列表(非 null)");
        // 无已掌握技能(源集空)→ 所有差距直接系统学习
        List<LearningPathFinder.Step> noSources = LearningPathFinder.buildPath(
                chain, Set.of(), List.of(1003L), Map.of(), Map.of(), List.of());
        assertEquals(List.of(1003L),
                noSources.stream().map(LearningPathFinder.Step::skillId).toList(),
                "源集空 → 不可达 → 直接系统学习目标");
        // 常量口径(4–6 步、≤3 跳、8h 默认;与设计 §5.9 对齐)
        assertEquals(6, LearningPathFinder.MAX_STEPS);
        assertEquals(4, LearningPathFinder.MIN_STEPS);
        assertEquals(3, LearningPathFinder.MAX_EVIDENCE_HOPS);
        assertEquals(8, LearningPathFinder.DEFAULT_HOURS);
    }
}