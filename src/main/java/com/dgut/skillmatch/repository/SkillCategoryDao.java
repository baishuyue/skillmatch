package com.dgut.skillmatch.repository;

import com.dgut.skillmatch.database.ConnectionManager;
import com.dgut.skillmatch.model.SkillCategory;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;

/** 技能分类字典 DAO(只读)。 */
public class SkillCategoryDao {
    private final ConnectionManager connectionManager;

    public SkillCategoryDao(ConnectionManager connectionManager) {
        this.connectionManager = connectionManager;
    }

    public List<SkillCategory> list() {
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT id, name, sort_order FROM skill_categories ORDER BY sort_order");
                 ResultSet rs = ps.executeQuery()) {
                List<SkillCategory> list = new ArrayList<>();
                while (rs.next()) {
                    list.add(new SkillCategory(rs.getLong(1), rs.getString(2), rs.getInt(3)));
                }
                return list;
            }
        });
    }
}