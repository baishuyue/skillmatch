package com.dgut.skillmatch.repository;

import com.dgut.skillmatch.database.ConnectionManager;
import com.dgut.skillmatch.model.Skill;
import com.dgut.skillmatch.model.SkillStatus;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 技能字典 DAO(学生端只读可选项;管理员可维护)。
 */
public class SkillDao {
    private final ConnectionManager connectionManager;

    public SkillDao(ConnectionManager connectionManager) {
        this.connectionManager = connectionManager;
    }

    /** 管理端展示行(含分类名)。 */
    public record SkillAdminRow(long id, String name, String categoryName,
                                String description, SkillStatus status) {
    }

    public List<Skill> list(boolean activeOnly) {
        String sql = activeOnly
                ? "SELECT id, name, category_id, description, status FROM skills "
                        + "WHERE status = 'ACTIVE' ORDER BY id"
                : "SELECT id, name, category_id, description, status FROM skills ORDER BY id";
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql);
                 ResultSet rs = ps.executeQuery()) {
                List<Skill> list = new ArrayList<>();
                while (rs.next()) {
                    list.add(map(rs));
                }
                return list;
            }
        });
    }

    public List<SkillAdminRow> listWithCategory() {
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT k.id, k.name, c.name AS category_name, k.description, k.status "
                            + "FROM skills k LEFT JOIN skill_categories c ON k.category_id = c.id "
                            + "ORDER BY k.id");
                 ResultSet rs = ps.executeQuery()) {
                List<SkillAdminRow> list = new ArrayList<>();
                while (rs.next()) {
                    list.add(new SkillAdminRow(rs.getLong(1), rs.getString(2),
                            rs.getString(3), rs.getString(4),
                            SkillStatus.valueOf(rs.getString(5))));
                }
                return list;
            }
        });
    }

    public Optional<Skill> findById(long id) {
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT id, name, category_id, description, status FROM skills WHERE id = ?")) {
                ps.setLong(1, id);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? Optional.of(map(rs)) : Optional.<Skill>empty();
                }
            }
        });
    }

    /** 同名检查(excludeId 供更新时排除自身,新增传 0)。 */
    public boolean existsByName(String name, long excludeId) {
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT COUNT(*) FROM skills WHERE name = ? AND id <> ?")) {
                ps.setString(1, name);
                ps.setLong(2, excludeId);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    return rs.getLong(1) > 0;
                }
            }
        });
    }

    public long insert(Connection conn, String name, Long categoryId, String description)
            throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO skills (name, category_id, description, status) "
                        + "VALUES (?, ?, ?, 'ACTIVE')",
                Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, name);
            setNullableLong(ps, 2, categoryId);
            ps.setString(3, description);
            ps.executeUpdate();
            try (ResultSet rs = ps.getGeneratedKeys()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    public void update(Connection conn, long id, String name, Long categoryId, String description)
            throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE skills SET name = ?, category_id = ?, description = ? WHERE id = ?")) {
            ps.setString(1, name);
            setNullableLong(ps, 2, categoryId);
            ps.setString(3, description);
            ps.setLong(4, id);
            ps.executeUpdate();
        }
    }

    public void updateStatus(Connection conn, long id, SkillStatus status) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE skills SET status = ? WHERE id = ?")) {
            ps.setString(1, status.name());
            ps.setLong(2, id);
            ps.executeUpdate();
        }
    }

    public int countAll() {
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement("SELECT COUNT(*) FROM skills");
                 ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1);
            }
        });
    }

    private static void setNullableLong(PreparedStatement ps, int index, Long value)
            throws SQLException {
        if (value == null) {
            ps.setNull(index, Types.BIGINT);
        } else {
            ps.setLong(index, value);
        }
    }

    private static Skill map(ResultSet rs) throws SQLException {
        return new Skill(rs.getLong("id"), rs.getString("name"),
                (Long) rs.getObject("category_id", Long.class),
                rs.getString("description"),
                SkillStatus.valueOf(rs.getString("status")));
    }
}