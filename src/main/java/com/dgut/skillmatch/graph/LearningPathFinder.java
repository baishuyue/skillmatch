package com.dgut.skillmatch.graph;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

/**
 * 学习路径查找(v3.0,设计 §5.9):多源 Dijkstra 从“已掌握技能(level ≥ 2)”
 * 到差距技能找最短学习路径;单边代价 = 1 + estimatedHours(目标技能)/100。
 *
 * <p>组合口径(§5.9.4):每个差距技能一条最短路径,路径节点中未掌握(不在源集)
 * 或即目标本身 → 按学习顺序成步;合并去重;路径 ≤ {@link #MAX_EVIDENCE_HOPS} 跳
 * 视作可补齐证据,无路径或超跳数 → 该技能直接系统学习(单步);步数上限
 * {@link #MAX_STEPS}(超出按差距优先序截断),不足 {@link #MIN_STEPS} 步
 * 补优势技能巩固步骤(补不齐则按实际步数返回)。</p>
 */
public final class LearningPathFinder {

    /** 学习路径一步:待学技能 + 资源标题与预计工时(资源可缺省)。 */
    public record Step(long skillId, String skillName, String resource, Integer hours) {
    }

    /** 最短路径:skillIds 含首尾、按学习顺序;空列表 = 无路径(不可达)。 */
    public record Path(List<Long> skillIds, double cost) {
    }

    /** 无资源技能的默认预计工时(§5.9.2:8 小时)。 */
    public static final int DEFAULT_HOURS = 8;

    /** 路径步数上限(§5.9.4)。 */
    public static final int MAX_STEPS = 6;

    /** 路径步数下限目标(不足则补优势巩固步骤)。 */
    public static final int MIN_STEPS = 4;

    /** 可补齐证据路径跳数上限(≤3 跳算可迁移补齐;>3 建议直接系统学习)。 */
    public static final int MAX_EVIDENCE_HOPS = 3;

    private LearningPathFinder() {
    }

    /**
     * 多源 Dijkstra:sources 中任一技能到 target 的最短路径(超源点口径)。
     *
     * @param hoursBySkill 技能 → 预计工时(缺省 {@link #DEFAULT_HOURS});
     *                    边代价 = 1 + hours(目标技能)/100
     */
    public static Path shortestPath(SkillGraph graph, Set<Long> sources, long target,
                                     Map<Long, Integer> hoursBySkill) {
        if (graph.skillName(target) == null) {
            return new Path(List.of(), Double.POSITIVE_INFINITY);
        }
        Map<Long, Double> dist = new HashMap<>();
        Map<Long, Long> parent = new HashMap<>();
        PriorityQueue<Node> queue = new PriorityQueue<>(
                Comparator.comparingDouble(Node::cost).thenComparingLong(Node::skillId));
        for (long source : sources) {
            if (graph.skillName(source) == null) {
                continue;
            }
            if (source == target) {
                // 目标本身已达到源口径(如 level=2)→ 零跳路径
                return new Path(List.of(target), 0.0);
            }
            dist.put(source, 0.0);
            parent.put(source, source);
            queue.add(new Node(source, 0.0));
        }
        Set<Long> done = new HashSet<>();
        while (!queue.isEmpty()) {
            Node node = queue.poll();
            if (!done.add(node.skillId())) {
                continue;
            }
            if (node.skillId() == target) {
                return pathOf(parent, target, node.cost());
            }
            for (GraphEdge edge : graph.outgoing(node.skillId())) {
                long v = edge.toSkillId();
                double candidate = dist.get(node.skillId()) + edgeCost(v, hoursBySkill);
                if (candidate < dist.getOrDefault(v, Double.POSITIVE_INFINITY)) {
                    dist.put(v, candidate);
                    parent.put(v, node.skillId());
                    queue.add(new Node(v, candidate));
                }
            }
        }
        return new Path(List.of(), Double.POSITIVE_INFINITY);
    }

    /**
     * 组合学习路径(4–6 步):差距技能按优先序(权重×(1−覆盖度) 降序,调用方排好)
     * 各取一条最短路径,未掌握的路径节点按学习顺序成步;去重合并、上限截断、
     * 不足 4 步补优势巩固步骤。
     *
     * @param gapsByPriority      差距技能 id(调用方已按差距权重降序排好)
     * @param resourceBySkill     技能 → 学习资源标题(可缺省)
     * @param hoursBySkill        技能 → 预计工时(缺省 8)
     * @param strengthsByPriority 优势技能 id(补步用,同按优先序)
     */
    public static List<Step> buildPath(SkillGraph graph, Set<Long> sources,
                                       List<Long> gapsByPriority,
                                       Map<Long, String> resourceBySkill,
                                       Map<Long, Integer> hoursBySkill,
                                       List<Long> strengthsByPriority) {
        List<Step> steps = new ArrayList<>();
        Set<Long> included = new HashSet<>();
        for (Long gap : gapsByPriority) {
            if (steps.size() >= MAX_STEPS) {
                break;
            }
            if (gap == null || graph.skillName(gap) == null || included.contains(gap)) {
                continue;
            }
            Path path = shortestPath(graph, sources, gap, hoursBySkill);
            if (path.skillIds().isEmpty() || path.skillIds().size() - 1 > MAX_EVIDENCE_HOPS) {
                // 无路径或超过可补齐跳数 → 该技能直接系统学习(单步)
                addStep(steps, included, gap, graph, resourceBySkill, hoursBySkill);
                continue;
            }
            // 路径节点成步:已掌握的中间技能跳过,目标本身保留(按学习顺序)
            for (long id : path.skillIds()) {
                if (steps.size() >= MAX_STEPS) {
                    break;
                }
                if (sources.contains(id) && id != gap) {
                    continue;
                }
                if (!included.contains(id)) {
                    addStep(steps, included, id, graph, resourceBySkill, hoursBySkill);
                }
            }
        }
        // 不足 4 步 → 补优势技能巩固步骤
        for (Long strength : strengthsByPriority) {
            if (steps.size() >= MIN_STEPS) {
                break;
            }
            if (strength == null || graph.skillName(strength) == null
                    || included.contains(strength)) {
                continue;
            }
            addStep(steps, included, strength, graph, resourceBySkill, hoursBySkill);
        }
        return steps;
    }

    /** 单边代价 = 1 + estimatedHours(目标技能)/100(§5.9.2)。 */
    static double edgeCost(long toSkillId, Map<Long, Integer> hoursBySkill) {
        int hours = hoursBySkill.getOrDefault(toSkillId, DEFAULT_HOURS);
        return 1.0 + hours / 100.0;
    }

    private static void addStep(List<Step> steps, Set<Long> included, long skillId,
                                 SkillGraph graph, Map<Long, String> resourceBySkill,
                                 Map<Long, Integer> hoursBySkill) {
        int hours = hoursBySkill.getOrDefault(skillId, DEFAULT_HOURS);
        steps.add(new Step(skillId, graph.skillName(skillId),
                resourceBySkill.get(skillId), hours));
        included.add(skillId);
    }

    /** parent 链还原路径(源点的 parent 自指,链止于源点)。 */
    private static Path pathOf(Map<Long, Long> parent, long target, double cost) {
        ArrayDeque<Long> stack = new ArrayDeque<>();
        long current = target;
        stack.push(current);
        while (true) {
            Long previous = parent.get(current);
            if (previous == null || previous == current) {
                break;
            }
            stack.push(previous);
            current = previous;
        }
        return new Path(new ArrayList<>(stack), cost);
    }

    private record Node(long skillId, double cost) {
    }
}