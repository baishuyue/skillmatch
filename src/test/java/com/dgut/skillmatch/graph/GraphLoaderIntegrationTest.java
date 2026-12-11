package com.dgut.skillmatch.graph;

import com.dgut.skillmatch.DbFixture;
import com.dgut.skillmatch.database.SchemaInitializer;
import com.dgut.skillmatch.util.SqlScriptRunner;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.sql.Connection;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 图谱加载器集成用例(P9 §3.3):测试库种子规模(先修 ≥ 20 / 相关 ≥ 20 / 共现 ≥ 30)、
 * 名字与别名解析、无向双向展开与先修单向、
 * 增量脚本幂等(重跑不重复)、老库升级 initialize() 幂等两遍不报错。
 */
class GraphLoaderIntegrationTest {

    @BeforeAll
    static void ensureDb() {
        DbFixture.ensureReady();
    }

    @Test
    @DisplayName("1 测试库图谱就绪且满足种子规模(先修 ≥20 / 相关 ≥20 / 共现 ≥30)")
    void loadedGraphMeetsSeedScale() {
        SkillGraph graph = GraphLoader.load(DbFixture.manager());
        assertTrue(graph.ready(), "就绪(节点 ≥20 / 边 ≥20 / 先修 ≥5 / 相关 ≥5)");
        assertTrue(graph.nodeCount() >= 20, "节点 ≥ 20(技能字典全量)");
        assertTrue(graph.prerequisiteCount() >= 20, "先修种子 ≥ 20 条(P9 种子规模)");
        assertTrue(graph.relatedCount() >= 20, "相关种子 ≥ 20 条");
        assertTrue(graph.coOccursCount() >= 30, "共现种子 ≥ 30 条");
        // 名字解析:官方名 + 别名同一 id
        long springBoot = graph.skillIdByName("Spring Boot");
        assertNotEquals(-1L, springBoot, "官方名可解析");
        assertEquals(springBoot, graph.skillIdByName("SpringBoot"), "别名 SpringBoot → 同一技能");
        assertEquals("Java", graph.skillName(graph.skillIdByName("Java")), "id → 名字回查");
        assertNotEquals(-1L, graph.skillIdByName("算法"), "中文名可解析");
        assertNotEquals(-1L, graph.skillIdByName("K8S"), "别名 K8S → Kubernetes");
        // 无向对双向展开:MySQL ↔ Redis(相关)两个方向都可达
        long mysql = graph.skillIdByName("MySQL");
        long redis = graph.skillIdByName("Redis");
        assertTrue(graph.outgoing(mysql).stream().anyMatch(e -> e.toSkillId() == redis),
                "MySQL 出边含 → Redis(无向正向)");
        assertTrue(graph.outgoing(redis).stream().anyMatch(e -> e.toSkillId() == mysql),
                "Redis 出边含 → MySQL(无向反向展开)");
        // 先修有向:Java → Spring Boot 只有正向
        long java = graph.skillIdByName("Java");
        assertTrue(graph.outgoing(java).stream().anyMatch(
                        e -> e.toSkillId() == springBoot
                                && e.type() == RelationType.PREREQUISITE),
                "Java → Spring Boot 先修正向存在");
        assertFalse(graph.outgoing(springBoot).stream().anyMatch(
                        e -> e.toSkillId() == java
                                && e.type() == RelationType.PREREQUISITE),
                "先修边不反向展开(Spring Boot 出边无 → Java 的先修)");
    }

    @Test
    @DisplayName("2 增量脚本幂等:重跑 graph_tables.sql 两遍不增行、端点技能全存在")
    void reRunningScriptKeepsRowCounts() throws Exception {
        long relationsBefore = DbFixture.queryLong(
                "SELECT COUNT(*) FROM skill_relations");
        long aliasesBefore = DbFixture.queryLong(
                "SELECT COUNT(*) FROM skill_aliases");
        assertTrue(relationsBefore >= 95, "种子 33 + 30 + 32 = 95 条(前置自检)");
        try (Connection conn = DbFixture.manager().getConnection()) {
            SqlScriptRunner.runResource(conn, "/sql/graph_tables.sql");
            SqlScriptRunner.runResource(conn, "/sql/graph_tables.sql");
        }
        assertEquals(relationsBefore, DbFixture.queryLong(
                "SELECT COUNT(*) FROM skill_relations"), "重跑两遍不产生重复行(uk + IGNORE)");
        assertEquals(aliasesBefore, DbFixture.queryLong(
                "SELECT COUNT(*) FROM skill_aliases"));
        assertEquals(0, DbFixture.queryLong(
                "SELECT COUNT(*) FROM skill_relations r WHERE NOT EXISTS "
                        + "(SELECT 1 FROM skills s WHERE s.id = r.from_skill_id) "
                        + "OR NOT EXISTS (SELECT 1 FROM skills s WHERE s.id = r.to_skill_id)"),
                "全部边的两端技能 id 都存在于技能字典(种子名字解析无写错)");
    }

    @Test
    @DisplayName("3 老库升级幂等:initialize() 再跑两遍不报错、图谱行数不变")
    void initializeTwiceKeepsGraphIntact() {
        long relationsBefore = DbFixture.queryLong(
                "SELECT COUNT(*) FROM skill_relations");
        new SchemaInitializer(DbFixture.manager()).initialize();
        new SchemaInitializer(DbFixture.manager()).initialize();
        assertEquals(relationsBefore, DbFixture.queryLong(
                "SELECT COUNT(*) FROM skill_relations"), "两遍幂等初始化不增行");
        assertTrue(GraphLoader.load(DbFixture.manager()).ready(), "升级后图谱就绪");
    }
}