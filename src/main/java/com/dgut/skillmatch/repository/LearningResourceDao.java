package com.dgut.skillmatch.repository;

import com.dgut.skillmatch.database.ConnectionManager;
import com.dgut.skillmatch.model.Difficulty;
import com.dgut.skillmatch.model.LearningResource;
import com.dgut.skillmatch.model.ResourceType;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/** 学习资源字典 DAO(生成学习路径时按技能取资源)。 */
public class LearningResourceDao {
    private final ConnectionManager connectionManager;

    public LearningResourceDao(ConnectionManager connectionManager) {
        this.connectionManager = connectionManager;
    }

    public List<LearningResource> listAll() {
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT id, skill_id, title, type, url, difficulty, estimated_hours "
                            + "FROM learning_resources ORDER BY id");
                 ResultSet rs = ps.executeQuery()) {
                List<LearningResource> list = new ArrayList<>();
                while (rs.next()) {
                    list.add(map(rs));
                }
                return list;
            }
        });
    }

    public List<LearningResource> listBySkill(long skillId) {
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT id, skill_id, title, type, url, difficulty, estimated_hours "
                            + "FROM learning_resources WHERE skill_id = ? "
                            + "ORDER BY difficulty, id")) {
                ps.setLong(1, skillId);
                try (ResultSet rs = ps.executeQuery()) {
                    List<LearningResource> list = new ArrayList<>();
                    while (rs.next()) {
                        list.add(map(rs));
                    }
                    return list;
                }
            }
        });
    }

    private static LearningResource map(ResultSet rs) throws SQLException {
        return new LearningResource(rs.getLong("id"), rs.getLong("skill_id"),
                rs.getString("title"), ResourceType.fromDb(rs.getString("type")),
                rs.getString("url"), Difficulty.fromDb(rs.getString("difficulty")),
                (Integer) rs.getObject("estimated_hours", Integer.class));
    }
}