package com.dgut.skillmatch.model;

import com.dgut.skillmatch.util.JsonUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 匹配洞察对象(P9 §3.1 #6):服务层用 Jackson 把 match_results.explanation 的
 * enhance 键解析成类型对象交给 UI —— UI 与 v4 工程师不自己解析 JSON。
 *
 * <p>结构(与 explanation JSON 的 enhance 键一一对应):
 * <pre>
 * enhance: {
 *   effectiveVersion: "2.1",            // 实际生效版本(回退时与请求版本不同)
 *   requestedVersion:  "3.0",            // 单次运行请求版本(未覆盖时与 effective 相同)
 *   fallbackReason:    "GRAPH_EMPTY",    // 回退原因,未回退为 null
 *   mmr: { applied: true, rankBeforeMmr: 3 },       // v2.1 MMR 信息
 *   counterfactual: [ { skill, fromLevel, toLevel, delta, predictedScore } ],
 *   graph: { coverage, confidence, paths: [ { target, path: [Java, Spring Boot, ...] } ] },
 *   learningPath: [ { skill, resource, hours } ]   // v3.0 图谱学习路径(只读,不落 learning_paths 表)
 * }
 * </pre>
 *
 * <p>本对象<strong>永不为 null</strong>(无 enhance 键的老行解析为空洞察);
 * 内部字段在版本不适用时为 null / 空列表。
 * v2.0 历史行无 enhance 键 → 全部字段空(effectiveVersion 也为 null,
 * UI 展示时回退到 recommendation_runs.algorithm_version)。
 */
public record MatchInsights(String effectiveVersion, String requestedVersion,
                            String fallbackReason,
                            Boolean mmrApplied, Integer rankBeforeMmr,
                            List<CounterfactualItem> counterfactuals,
                            Double graphCoverage, Double graphConfidence,
                            List<GraphPath> graphPaths, List<PathStep> learningPath) {

    /** 无 enhance 键 / 字段缺失时的空洞察(所有字段为 null 或空列表)。 */
    public static MatchInsights empty() {
        return new MatchInsights(null, null, null, null, null,
                List.of(), null, null, List.of(), List.of());
    }

    /** 反事实条目(enhance.counterfactual 元素)。 */
    public record CounterfactualItem(String skill, int fromLevel, int toLevel,
                                     double delta, double predictedScore) {
    }

    /** 图谱路径证据(enhance.graph.paths 元素):差距技能 + 已掌握技能到它的最短路径。 */
    public record GraphPath(String target, List<String> path) {
    }

    /** 学习路径步骤(enhance.learningPath 元素):技能 + 资源 + 预计工时。 */
    public record PathStep(String skill, String resource, Integer hours) {
    }

    /**
     * 从 explanation JSON 解析洞察(只读,失败不抛:
     * explanation 结构异常时返回空洞察,老行/异常行都能渲染)。
     */
    public static MatchInsights fromExplanation(String explanationJson) {
        if (explanationJson == null || explanationJson.isBlank()) {
            return empty();
        }
        try {
            return parse(JsonUtils.readMap(explanationJson));
        } catch (RuntimeException e) {
            return empty();
        }
    }

    @SuppressWarnings("unchecked")
    static MatchInsights parse(Map<String, Object> root) {
        Object enhance = root == null ? null : root.get("enhance");
        if (!(enhance instanceof Map<?, ?> enhanceMap)) {
            return empty();
        }
        Map<String, Object> m = (Map<String, Object>) enhanceMap;
        Map<String, Object> mmr = m.get("mmr") instanceof Map<?, ?> mmrMap
                ? (Map<String, Object>) mmrMap : null;
        return new MatchInsights(
                str(m.get("effectiveVersion")),
                str(m.get("requestedVersion")),
                str(m.get("fallbackReason")),
                mmr == null ? null : bool(mmr.get("applied")),
                mmr == null ? null : intOrNull(mmr.get("rankBeforeMmr")),
                counterfactuals(m.get("counterfactual")),
                graphDouble(m, "coverage"),
                graphDouble(m, "confidence"),
                paths(m.get("graph")),
                steps(m.get("learningPath")));
    }

    private static String str(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static Boolean bool(Object value) {
        return value instanceof Boolean b ? b : null;
    }

    private static Integer intOrNull(Object value) {
        return value instanceof Number n ? Integer.valueOf(n.intValue()) : null;
    }

    private static int intVal(Object value) {
        return value instanceof Number n ? n.intValue() : 0;
    }

    private static double dbl(Object value) {
        return value instanceof Number n ? n.doubleValue() : 0.0;
    }

    /** enhance.graph.{key} 的数值字段(graph 键缺失或非数值 → null)。 */
    private static Double graphDouble(Map<String, Object> m, String key) {
        if (m.get("graph") instanceof Map<?, ?> g && g.get(key) instanceof Number n) {
            return Double.valueOf(n.doubleValue());
        }
        return null;
    }

    private static List<CounterfactualItem> counterfactuals(Object value) {
        List<CounterfactualItem> list = new ArrayList<>();
        if (value instanceof List<?> rows) {
            for (Object row : rows) {
                if (row instanceof Map<?, ?> m) {
                    list.add(new CounterfactualItem(
                            str(m.get("skill")),
                            intVal(m.get("fromLevel")),
                            intVal(m.get("toLevel")),
                            dbl(m.get("delta")),
                            dbl(m.get("predictedScore"))));
                }
            }
        }
        return List.copyOf(list);
    }

    private static List<GraphPath> paths(Object value) {
        List<GraphPath> list = new ArrayList<>();
        if (value instanceof Map<?, ?> graph && graph.get("paths") instanceof List<?> rows) {
            for (Object row : rows) {
                if (row instanceof Map<?, ?> m) {
                    List<String> path = new ArrayList<>();
                    if (m.get("path") instanceof List<?> names) {
                        for (Object name : names) {
                            path.add(name == null ? "" : String.valueOf(name));
                        }
                    }
                    list.add(new GraphPath(str(m.get("target")), List.copyOf(path)));
                }
            }
        }
        return List.copyOf(list);
    }

    private static List<PathStep> steps(Object value) {
        List<PathStep> list = new ArrayList<>();
        if (value instanceof List<?> rows) {
            for (Object row : rows) {
                if (row instanceof Map<?, ?> m) {
                    list.add(new PathStep(str(m.get("skill")), str(m.get("resource")),
                            intOrNull(m.get("hours"))));
                }
            }
        }
        return List.copyOf(list);
    }
}