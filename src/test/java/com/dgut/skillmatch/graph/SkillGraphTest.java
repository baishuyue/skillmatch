package com.dgut.skillmatch.graph;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 内存技能图构建与校验用例(P9 §3.3):
 * 构建期拒绝脏数据(自环/未登记技能/负权重/重复边/空类型)、
 * 无向对双向展开、先修单向、就绪下限(20/20/5/5)、名字与别名解析、空图未就绪。
 */
class SkillGraphTest {

    // ------------------------------------------------------------ 构建校验

    @Test
    @DisplayName("1 脏数据拒绝:自环 / 未登记端点 / 负权重 / 空类型 / 重复边 / 重复 id / 别名指向未登记")
    void builderRejectsDirtyData() {
        assertThrows(IllegalArgumentException.class,
                () -> SkillGraph.builder().addSkill(1, "A").addSkill(2, "B")
                        .addEdge(1, 1, RelationType.PREREQUISITE, 1.0),
                "自环边拒绝");
        assertThrows(IllegalArgumentException.class,
                () -> SkillGraph.builder().addSkill(1, "A")
                        .addEdge(1, 99, RelationType.PREREQUISITE, 1.0),
                "终点未登记拒绝");
        assertThrows(IllegalArgumentException.class,
                () -> SkillGraph.builder().addSkill(1, "A")
                        .addEdge(99, 1, RelationType.PREREQUISITE, 1.0),
                "起点未登记拒绝");
        assertThrows(IllegalArgumentException.class,
                () -> SkillGraph.builder().addSkill(1, "A").addSkill(2, "B")
                        .addEdge(1, 2, null, 1.0),
                "空类型拒绝");
        assertThrows(IllegalArgumentException.class,
                () -> SkillGraph.builder().addSkill(1, "A").addSkill(2, "B")
                        .addEdge(1, 2, RelationType.RELATED, -0.1),
                "负权重拒绝");
        assertThrows(IllegalArgumentException.class,
                () -> SkillGraph.builder().addSkill(1, "A").addSkill(2, "B")
                        .addEdge(1, 2, RelationType.PREREQUISITE, 1.0)
                        .addEdge(1, 2, RelationType.PREREQUISITE, 1.0),
                "重复有向边拒绝");
        assertThrows(IllegalArgumentException.class,
                () -> SkillGraph.builder().addSkill(1, "A").addSkill(2, "B")
                        .addEdge(1, 2, RelationType.RELATED, 0.5)
                        .addEdge(2, 1, RelationType.RELATED, 0.5),
                "同对无向边(两个方向)拒绝");
        assertThrows(IllegalArgumentException.class,
                () -> SkillGraph.builder().addSkill(1, "A").addSkill(1, "重复"),
                "重复技能 id 拒绝");
        assertThrows(IllegalArgumentException.class,
                () -> SkillGraph.builder().addSkill(1, "A").addSkill(3, "C")
                        .addAlias("别", 99),
                "别名指向未登记技能拒绝");
        assertThrows(IllegalArgumentException.class,
                () -> SkillGraph.builder().addSkill(1, null),
                "空技能名拒绝");
    }

    @Test
    @DisplayName("2 就绪下限:节点 ≥ 20 / 边 ≥ 20 / 先修 ≥ 5 / 相关 ≥ 5(不满足 → 未就绪)")
    void readyThresholdsEnforced() {
        // 25 节点但只有 8 条边(且先修/相关各 4 < 5)→ 未就绪
        SkillGraph.Builder small = skills(25);
        for (int i = 1; i <= 4; i++) {
            small.addEdge(i, i + 10, RelationType.PREREQUISITE, 1.0);
            small.addEdge(i, i + 9, RelationType.RELATED, 0.5);
        }
        SkillGraph notReady = small.build();
        assertFalse(notReady.ready(), "边 8 < 20(且先修 4 < 5)→ 未就绪");
        assertEquals(SkillGraph.REASON_NOT_READY, notReady.fallbackReason(),
                "未就绪原因 = GRAPH_NOT_READY(引擎回退依据)");

        // 25 节点 + 先修 5 + 相关 5 + 共现 10 = 20 条边 → 就绪
        SkillGraph.Builder enough = skills(25);
        for (int i = 1; i <= 5; i++) {
            enough.addEdge(i, i + 10, RelationType.PREREQUISITE, 1.0);
            enough.addEdge(i, i + 9, RelationType.RELATED, 0.5);
        }
        for (int i = 1; i <= 10; i++) {
            enough.addEdge(i + 2, i + 12, RelationType.CO_OCCURS, 0.5);
        }
        SkillGraph ready = enough.build();
        assertTrue(ready.ready(), "满足下限(20/20/5/5)→ 就绪");
        assertNull(ready.fallbackReason(), "就绪时原因为 null");
        assertEquals(25, ready.nodeCount());
        assertEquals(20, ready.edgeCount(), "边数 = 先修 5 + 相关 5 + 共现 10");
        assertEquals(5, ready.prerequisiteCount());
        assertEquals(5, ready.relatedCount());
        assertEquals(10, ready.coOccursCount());

        // 节点不足 20:边够也未就绪
        SkillGraph.Builder tooFewNodes = skills(19);
        for (int i = 1; i <= 6; i++) {
            tooFewNodes.addEdge(i, i + 10, RelationType.PREREQUISITE, 1.0);
            tooFewNodes.addEdge(i, i + 9, RelationType.RELATED, 0.5);
        }
        assertFalse(tooFewNodes.build().ready(), "节点 19 < 20 → 未就绪");
    }

    @Test
    @DisplayName("3 无向对双向展开;先修只正向(outgoing/incoming 两侧实证)")
    void undirectedExpandedAndPrerequisiteDirected() {
        SkillGraph graph = SkillGraph.builder()
                .addSkill(1, "Java").addSkill(9, "Spring Boot")
                .addSkill(24, "MySQL").addSkill(15, "Redis")
                .addEdge(24, 15, RelationType.RELATED, 0.6)
                .addEdge(1, 9, RelationType.PREREQUISITE, 1.0)
                .build();
        // RELATED 双向:MySQL → Redis 与 Redis → MySQL 都在出边里
        assertEquals(1, countTo(graph.outgoing(24), 15, RelationType.RELATED),
                "MySQL 出边含 → Redis(正向)");
        assertEquals(1, countTo(graph.outgoing(15), 24, RelationType.RELATED),
                "Redis 出边含 → MySQL(反向展开)");
        assertEquals(1, countFrom(graph.incoming(15), 24, RelationType.RELATED),
                "Redis 入边含 MySQL → Redis");
        assertEquals(1, countFrom(graph.incoming(24), 15, RelationType.RELATED),
                "MySQL 入边含 Redis → MySQL(反向展开)");
        // PREREQUISITE 单向:Java → Spring Boot 只有正向
        assertEquals(1, countTo(graph.outgoing(1), 9, RelationType.PREREQUISITE),
                "Java → Spring Boot 先修正向");
        assertEquals(0, countTo(graph.outgoing(9), 1, RelationType.PREREQUISITE),
                "先修不反向展开:Spring Boot 出边无 → Java");
        assertEquals(0, graph.outgoing(9).size() + graph.incoming(1).size(),
                "Spring Boot 出边空且 Java 入边空(先修单向)");
    }

    @Test
    @DisplayName("4 名字/别名解析:trim + 大小写不敏感 + 别名与名字一致(未登记 → -1)")
    void nameAndAliasResolution() {
        SkillGraph graph = SkillGraph.builder()
                .addSkill(1, "Java").addSkill(24, "MySQL").addSkill(9, "Spring Boot")
                .addAlias("mydb", 24)
                .addAlias("SpringBoot", 9)
                .build();
        assertEquals(24, graph.skillIdByName("MySQL"));
        assertEquals(24, graph.skillIdByName(" mysql "), "trim 后匹配");
        assertEquals(24, graph.skillIdByName("MYSQL"), "大小写不敏感");
        assertEquals(24, graph.skillIdByName("mydb"), "别名解析");
        assertEquals(9, graph.skillIdByName("SpringBoot"), "别名与官方名不同值也可解析");
        assertEquals(-1, graph.skillIdByName("不存在的技能"), "未登记 → -1");
        assertEquals(-1, graph.skillIdByName(null), "null 安全 → -1");
        assertEquals("MySQL", graph.skillName(24));
        assertNull(graph.skillName(999), "未登记 id → null");
        assertEquals(3, graph.skillIds().size());
        assertTrue(graph.outgoing(999).isEmpty(), "未登记技能出边 → 空列表(非 null)");
    }

    @Test
    @DisplayName("5 空图未就绪;loadFailed 透传原因;同对多类型边(先修+共现)合法")
    void emptyAndMultiTypePair() {
        SkillGraph empty = SkillGraph.empty();
        assertFalse(empty.ready());
        assertEquals(SkillGraph.REASON_NOT_READY, empty.fallbackReason());
        assertTrue(empty.skillIds().isEmpty());
        assertEquals(0, empty.nodeCount());
        assertEquals(0, empty.edgeCount());
        assertTrue(empty.outgoing(1).isEmpty());
        assertEquals(SkillGraph.REASON_LOAD_ERROR,
                SkillGraph.loadFailed(SkillGraph.REASON_LOAD_ERROR).fallbackReason(),
                "loadFailed 原因透传(引擎写入 enhance.fallbackReason)");

        // 同一对技能允许先修 + 共现两条边(类型不同,唯一键含 relation_type)
        SkillGraph graph = SkillGraph.builder()
                .addSkill(1, "Java").addSkill(2, "Spring Boot")
                .addEdge(1, 2, RelationType.PREREQUISITE, 1.0)
                .addEdge(1, 2, RelationType.CO_OCCURS, 0.8)
                .build();
        assertEquals(2, countTo(graph.outgoing(1), 2, null),
                "Java 出边同时有先修与共现到 Spring Boot");
    }

    // ------------------------------------------------------------ 工厂

    /** 登记技能1..技能count(节点数可调)。 */
    private static SkillGraph.Builder skills(int count) {
        SkillGraph.Builder builder = SkillGraph.builder();
        for (long i = 1; i <= count; i++) {
            builder.addSkill(i, "技能" + i);
        }
        return builder;
    }

    private static int countTo(List<GraphEdge> edges, long to, RelationType type) {
        int count = 0;
        for (GraphEdge edge : edges) {
            if (edge.toSkillId() == to && (type == null || edge.type() == type)) {
                count++;
            }
        }
        return count;
    }

    private static int countFrom(List<GraphEdge> edges, long from, RelationType type) {
        int count = 0;
        for (GraphEdge edge : edges) {
            if (edge.fromSkillId() == from && (type == null || edge.type() == type)) {
                count++;
            }
        }
        return count;
    }
}