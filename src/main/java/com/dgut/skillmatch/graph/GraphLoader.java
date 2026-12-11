package com.dgut.skillmatch.graph;

import com.dgut.skillmatch.database.ConnectionManager;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

/**
 * 技能图谱加载器:skills 字典(节点)+ skill_aliases(名字归一化)+
 * skill_relations(先修/相关/共现边;无向对双向展开)。
 *
 * <p>加载失败不抛出:返回未就绪图(原因 {@link SkillGraph#REASON_LOAD_ERROR}),
 * 引擎据此整体回退 v2.0(§10.2);脏数据自环等构建期拒绝同样按加载失败处理。</p>
 */
public final class GraphLoader {

    private GraphLoader() {
    }

    /** 从库加载图谱;失败(DB 异常/构建拒绝)→ 未就绪图,不抛出。 */
    public static SkillGraph load(ConnectionManager connectionManager) {
        try {
            return connectionManager.withConn(GraphLoader::loadWithConn);
        } catch (RuntimeException e) {
            return SkillGraph.loadFailed(SkillGraph.REASON_LOAD_ERROR);
        }
    }

    private static SkillGraph loadWithConn(Connection conn) throws SQLException {
        SkillGraph.Builder builder = SkillGraph.builder();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT id, name FROM skills WHERE status = 'ACTIVE'");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                builder.addSkill(rs.getLong(1), rs.getString(2));
            }
        }
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT skill_id, alias FROM skill_aliases");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                builder.addAlias(rs.getString(2), rs.getLong(1));
            }
        }
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT from_skill_id, to_skill_id, relation_type, weight "
                        + "FROM skill_relations");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                RelationType type = RelationType.fromDb(rs.getString(3));
                // 防御:未知关系类型跳过(ENUM 列正常不会出现)
                if (type == null) {
                    continue;
                }
                builder.addEdge(rs.getLong(1), rs.getLong(2), type, rs.getDouble(4));
            }
        }
        return builder.build();
    }
}