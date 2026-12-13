package com.dgut.skillmatch.graph;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 内存技能图:v3.0 图谱引擎的数据基础(P9 §3.3,设计 §4.3)。
 *
 * <p>不可变;由 {@link Builder} 构建,构建期校验并拒绝脏数据:
 * 自环、未登记技能 id、负权重、重复边。无向对(RELATED / CO_OCCURS)
 * 双向展开进邻接表;每对只计一次边数。</p>
 *
 * <p>就绪口径(设计 §4.3 下限):节点 ≥ {@link #MIN_NODES}、
 * 边 ≥ {@link #MIN_EDGES}、PREREQUISITE ≥ {@link #MIN_PREREQUISITE}、
 * RELATED ≥ {@link #MIN_RELATED};不满足 → ready=false,
 * 引擎整体回退 v2.0(§10.2)。</p>
 */
public final class SkillGraph {

    /** 引擎回退原因常量:规模不达标(含空图)。 */
    public static final String REASON_NOT_READY = "GRAPH_NOT_READY";
    /** 引擎回退原因常量:加载失败(DB 异常)。 */
    public static final String REASON_LOAD_ERROR = "GRAPH_LOAD_ERROR";

    /** 就绪下限:节点数(设计 §4.3)。 */
    public static final int MIN_NODES = 20;
    /** 就绪下限:边数(无向对只计一次)。 */
    public static final int MIN_EDGES = 20;
    /** 就绪下限:先修边数。 */
    public static final int MIN_PREREQUISITE = 5;
    /** 就绪下限:相关边数。 */
    public static final int MIN_RELATED = 5;

    private final Map<Long, String> skillNames;
    private final Map<String, Long> idsByName;
    private final Map<Long, List<GraphEdge>> outgoing;
    private final Map<Long, List<GraphEdge>> incoming;
    private final boolean ready;
    private final String fallbackReason;
    private final int prerequisiteCount;
    private final int relatedCount;
    private final int coOccursCount;

    private SkillGraph(Map<Long, String> skillNames, Map<String, Long> idsByName,
                        Map<Long, List<GraphEdge>> outgoing,
                        Map<Long, List<GraphEdge>> incoming,
                        boolean ready, String fallbackReason,
                        int prerequisiteCount, int relatedCount, int coOccursCount) {
        this.skillNames = Collections.unmodifiableMap(skillNames);
        this.idsByName = Collections.unmodifiableMap(idsByName);
        this.outgoing = wrapAdjacency(outgoing);
        this.incoming = wrapAdjacency(incoming);
        this.ready = ready;
        this.fallbackReason = fallbackReason;
        this.prerequisiteCount = prerequisiteCount;
        this.relatedCount = relatedCount;
        this.coOccursCount = coOccursCount;
    }

    private static Map<Long, List<GraphEdge>> wrapAdjacency(
            Map<Long, List<GraphEdge>> adjacency) {
        Map<Long, List<GraphEdge>> wrapped = new HashMap<>();
        for (Map.Entry<Long, List<GraphEdge>> entry : adjacency.entrySet()) {
            wrapped.put(entry.getKey(), Collections.unmodifiableList(entry.getValue()));
        }
        return Collections.unmodifiableMap(wrapped);
    }

    public static Builder builder() {
        return new Builder();
    }

    /** 空图(未就绪,原因 GRAPH_NOT_READY)。 */
    public static SkillGraph empty() {
        return new SkillGraph(Map.of(), Map.of(), Map.of(), Map.of(),
                false, REASON_NOT_READY, 0, 0, 0);
    }

    /** 未就绪图(加载失败等原因非空时)。 */
    public static SkillGraph loadFailed(String reason) {
        return new SkillGraph(Map.of(), Map.of(), Map.of(), Map.of(),
                false, reason, 0, 0, 0);
    }

    /** 是否满足就绪下限(引擎据此决定跑图谱还是回退)。 */
    public boolean ready() {
        return ready;
    }

    /** 未就绪原因(就绪时 null);引擎写入 enhance.fallbackReason。 */
    public String fallbackReason() {
        return fallbackReason;
    }

    /** 全部技能 id(插入序,迭代确定性)。 */
    public Set<Long> skillIds() {
        return skillNames.keySet();
    }

    /** 技能名(未登记返回 null)。 */
    public String skillName(long skillId) {
        return skillNames.get(skillId);
    }

    /** 名字/别名 → 技能 id(trim + 小写匹配;未登记返回 -1)。 */
    public long skillIdByName(String name) {
        if (name == null) {
            return -1L;
        }
        Long id = idsByName.get(name.trim().toLowerCase(Locale.ROOT));
        return id == null ? -1L : id;
    }

    /** 字典的只读视图，含规范名和数据库别名；供多词技能扫描器一次性构建索引。 */
    public Map<String, Long> skillDictionary() {
        return idsByName;
    }

    /** 出边视图(含无向边双向展开;未登记技能 → 空列表)。 */
    public List<GraphEdge> outgoing(long skillId) {
        List<GraphEdge> edges = outgoing.get(skillId);
        return edges == null ? List.of() : edges;
    }

    /** 入边视图(含无向边双向展开;未登记技能 → 空列表)。 */
    public List<GraphEdge> incoming(long skillId) {
        List<GraphEdge> edges = incoming.get(skillId);
        return edges == null ? List.of() : edges;
    }

    /** 节点数。 */
    public int nodeCount() {
        return skillNames.size();
    }

    /** 边数(先修条数 + 无向对数,无向只计一次)。 */
    public int edgeCount() {
        return prerequisiteCount + relatedCount + coOccursCount;
    }

    /** 先修边数。 */
    public int prerequisiteCount() {
        return prerequisiteCount;
    }

    /** 相关边数(无向对数)。 */
    public int relatedCount() {
        return relatedCount;
    }

    /** 共现边数(无向对数)。 */
    public int coOccursCount() {
        return coOccursCount;
    }

    /**
     * 构建器:校验并拒绝自环、未登记技能、负权重、重复边;
     * 邻接表按插入序,保证下游迭代确定性。
     */
    public static final class Builder {
        private final Map<Long, String> skillNames = new LinkedHashMap<>();
        private final Map<String, Long> idsByName = new HashMap<>();
        private final Map<Long, List<GraphEdge>> outgoing = new HashMap<>();
        private final Map<Long, List<GraphEdge>> incoming = new HashMap<>();
        private final Set<String> directedSeen = new HashSet<>();
        private final Set<String> undirectedSeen = new HashSet<>();
        private int prerequisiteCount;
        private int relatedCount;
        private int coOccursCount;

        /** 登记技能节点(id 重复或名为空 → 拒绝)。 */
        public Builder addSkill(long id, String name) {
            if (skillNames.containsKey(id)) {
                throw new IllegalArgumentException("重复技能 id: " + id);
            }
            if (name == null || name.isBlank()) {
                throw new IllegalArgumentException("技能名为空: " + id);
            }
            skillNames.put(id, name);
            idsByName.put(name.trim().toLowerCase(Locale.ROOT), id);
            return this;
        }

        /** 登记别名(指向未登记技能 → 拒绝;已有名字优先保留)。 */
        public Builder addAlias(String alias, long skillId) {
            if (!skillNames.containsKey(skillId)) {
                throw new IllegalArgumentException("别名指向未登记技能: " + skillId);
            }
            if (alias != null && !alias.isBlank()) {
                idsByName.putIfAbsent(alias.trim().toLowerCase(Locale.ROOT), skillId);
            }
            return this;
        }

        /** 加边(PREREQUISITE 有向;RELATED / CO_OCCURS 无向双向展开)。 */
        public Builder addEdge(long from, long to, RelationType type, double weight) {
            if (type == null) {
                throw new IllegalArgumentException("关系类型为空");
            }
            if (!skillNames.containsKey(from)) {
                throw new IllegalArgumentException("边引用未登记技能(起点): " + from);
            }
            if (!skillNames.containsKey(to)) {
                throw new IllegalArgumentException("边引用未登记技能(终点): " + to);
            }
            if (from == to) {
                throw new IllegalArgumentException("自环边被拒绝: " + from + " -> " + to);
            }
            if (weight < 0.0) {
                throw new IllegalArgumentException("负权重被拒绝: " + weight);
            }
            if (type.undirected()) {
                String pairKey = type.name() + ":" + Math.min(from, to) + ":" + Math.max(from, to);
                if (!undirectedSeen.add(pairKey)) {
                    throw new IllegalArgumentException("重复无向边被拒绝: " + pairKey);
                }
                GraphEdge forward = new GraphEdge(from, to, type, weight);
                outgoing.computeIfAbsent(from, k -> new ArrayList<>()).add(forward);
                incoming.computeIfAbsent(to, k -> new ArrayList<>()).add(forward);
                GraphEdge backward = forward.reversed();
                outgoing.computeIfAbsent(to, k -> new ArrayList<>()).add(backward);
                incoming.computeIfAbsent(from, k -> new ArrayList<>()).add(backward);
                if (type == RelationType.RELATED) {
                    relatedCount++;
                } else {
                    coOccursCount++;
                }
            } else {
                String pairKey = type.name() + ":" + from + ":" + to;
                if (!directedSeen.add(pairKey)) {
                    throw new IllegalArgumentException("重复有向边被拒绝: " + pairKey);
                }
                GraphEdge edge = new GraphEdge(from, to, type, weight);
                outgoing.computeIfAbsent(from, k -> new ArrayList<>()).add(edge);
                incoming.computeIfAbsent(to, k -> new ArrayList<>()).add(edge);
                prerequisiteCount++;
            }
            return this;
        }

        /** 结构造图(就绪下限不满足 → 未就绪,原因 GRAPH_NOT_READY)。 */
        public SkillGraph build() {
            boolean ready = skillNames.size() >= MIN_NODES
                    && edgeCountOf() >= MIN_EDGES
                    && prerequisiteCount >= MIN_PREREQUISITE
                    && relatedCount >= MIN_RELATED;
            return new SkillGraph(skillNames, idsByName, outgoing, incoming, ready,
                    ready ? null : REASON_NOT_READY,
                    prerequisiteCount, relatedCount, coOccursCount);
        }

        private int edgeCountOf() {
            return prerequisiteCount + relatedCount + coOccursCount;
        }
    }
}