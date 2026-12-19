package com.dgut.skillmatch.repository;

import com.dgut.skillmatch.database.ConnectionManager;
import com.dgut.skillmatch.model.LearningPath;
import com.dgut.skillmatch.model.LearningPathItem;
import com.dgut.skillmatch.model.PathStatus;
import com.dgut.skillmatch.util.JdbcTimes;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** 学习路径 DAO(同一学生同时最多一条 ACTIVE,BIZ-005)。 */
public class LearningPathDao {
    private final ConnectionManager connectionManager;

    public LearningPathDao(ConnectionManager connectionManager) {
        this.connectionManager = connectionManager;
    }

    public boolean hasActivePath(long studentId) {
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT COUNT(*) FROM learning_paths WHERE student_id = ? AND status = 'ACTIVE'")) {
                ps.setLong(1, studentId);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    return rs.getLong(1) > 0;
                }
            }
        });
    }

    public Optional<LearningPath> findActiveByStudent(long studentId) {
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT id, student_id, target_job_id, title, status, created_at "
                            + "FROM learning_paths WHERE student_id = ? AND status = 'ACTIVE' "
                            + "ORDER BY created_at DESC LIMIT 1")) {
                ps.setLong(1, studentId);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? Optional.of(map(rs)) : Optional.<LearningPath>empty();
                }
            }
        });
    }

    public Optional<LearningPath> findById(long id) {
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT id, student_id, target_job_id, title, status, created_at "
                            + "FROM learning_paths WHERE id = ?")) {
                ps.setLong(1, id);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? Optional.of(map(rs)) : Optional.<LearningPath>empty();
                }
            }
        });
    }

    /** 事务内按同一连接读回:findById(long) 走连接池新连接,读不到未提交行(BUG-002 修复)。 */
    public Optional<LearningPath> findById(Connection conn, long id) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT id, student_id, target_job_id, title, status, created_at "
                        + "FROM learning_paths WHERE id = ?")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(map(rs)) : Optional.<LearningPath>empty();
            }
        }
    }

    /** 路径条目(含技能与资源名,展示用)。 */
    public List<LearningPathItem> listItems(long pathId) {
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT i.id, i.path_id, i.skill_id, k.name AS skill_name, i.resource_id, "
                            + "r.title AS resource_title, i.priority, i.estimated_hours, "
                            + "i.done, i.due_date "
                            + "FROM learning_path_items i "
                            + "JOIN skills k ON i.skill_id = k.id "
                            + "LEFT JOIN learning_resources r ON i.resource_id = r.id "
                            + "WHERE i.path_id = ? ORDER BY i.priority")) {
                ps.setLong(1, pathId);
                try (ResultSet rs = ps.executeQuery()) {
                    List<LearningPathItem> list = new ArrayList<>();
                    while (rs.next()) {
                        list.add(mapItem(rs));
                    }
                    return list;
                }
            }
        });
    }

    public long insert(Connection conn, long studentId, long targetJobId, String title)
            throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO learning_paths (student_id, target_job_id, title, status) "
                        + "VALUES (?, ?, ?, 'ACTIVE')",
                Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, studentId);
            ps.setLong(2, targetJobId);
            ps.setString(3, title);
            ps.executeUpdate();
            try (ResultSet rs = ps.getGeneratedKeys()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    public void updateStatus(Connection conn, long pathId, PathStatus status) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE learning_paths SET status = ? WHERE id = ?")) {
            ps.setString(1, status.name());
            ps.setLong(2, pathId);
            ps.executeUpdate();
        }
    }

    public void insertItem(Connection conn, long pathId, long skillId, Long resourceId,
                           int priority, Integer estimatedHours) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO learning_path_items (path_id, skill_id, resource_id, priority, "
                        + "estimated_hours, done) VALUES (?, ?, ?, ?, ?, 0)")) {
            ps.setLong(1, pathId);
            ps.setLong(2, skillId);
            if (resourceId == null) {
                ps.setNull(3, java.sql.Types.BIGINT);
            } else {
                ps.setLong(3, resourceId);
            }
            ps.setInt(4, priority);
            if (estimatedHours == null) {
                ps.setNull(5, java.sql.Types.INTEGER);
            } else {
                ps.setInt(5, estimatedHours);
            }
            ps.executeUpdate();
        }
    }

    /** Recheck the writable path and item using current reads on the caller's transaction.
     * Lock the parent first: completion and archival serialize on that same path row. */
    public boolean updateActiveItemDone(Connection conn, long pathId, long studentId,
                                        long itemId, boolean done) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT id FROM learning_paths WHERE id = ? AND student_id = ? AND status = 'ACTIVE' FOR UPDATE")) {
            ps.setLong(1, pathId);
            ps.setLong(2, studentId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return false;
            }
        }
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT id FROM learning_path_items WHERE id = ? AND path_id = ? FOR UPDATE")) {
            ps.setLong(1, itemId);
            ps.setLong(2, pathId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return false;
            }
        }
        // Existence is known under lock. Repeating the current value is a valid no-op,
        // regardless of whether the driver reports matched rows or only changed rows.

        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE learning_path_items SET done = ? WHERE id = ?")) {
            ps.setInt(1, done ? 1 : 0);
            ps.setLong(2, itemId);
            ps.executeUpdate();
        }
        return true;
    }

    /** 单个路径条目(勾选完成时反查所属路径)。 */
    public Optional<LearningPathItem> findItemById(long itemId) {
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT i.id, i.path_id, i.skill_id, k.name AS skill_name, "
                            + "i.resource_id, r.title AS resource_title, i.priority, "
                            + "i.estimated_hours, i.done, i.due_date "
                            + "FROM learning_path_items i "
                            + "JOIN skills k ON i.skill_id = k.id "
                            + "LEFT JOIN learning_resources r ON i.resource_id = r.id "
                            + "WHERE i.id = ?")) {
                ps.setLong(1, itemId);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next()
                            ? Optional.of(mapItem(rs))
                            : Optional.<LearningPathItem>empty();
                }
            }
        });
    }

    /** 列顺序与 listItems/findItemById 的 SELECT 列一致。 */
    private static LearningPathItem mapItem(ResultSet rs) throws SQLException {
        return new LearningPathItem(rs.getLong(1), rs.getLong(2),
                rs.getLong(3), rs.getString(4),
                (Long) rs.getObject("resource_id", Long.class),
                rs.getString(6), rs.getInt(7),
                (Integer) rs.getObject("estimated_hours", Integer.class),
                rs.getInt("done") == 1,
                JdbcTimes.getDate(rs, "due_date"));
    }

    public List<LearningPath> listByStudent(long studentId) {
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT id, student_id, target_job_id, title, status, created_at "
                            + "FROM learning_paths WHERE student_id = ? ORDER BY created_at DESC")) {
                ps.setLong(1, studentId);
                try (ResultSet rs = ps.executeQuery()) {
                    List<LearningPath> list = new ArrayList<>();
                    while (rs.next()) {
                        list.add(map(rs));
                    }
                    return list;
                }
            }
        });
    }

    private static LearningPath map(ResultSet rs) throws SQLException {
        return new LearningPath(rs.getLong("id"), rs.getLong("student_id"),
                rs.getLong("target_job_id"), rs.getString("title"),
                PathStatus.valueOf(rs.getString("status")),
                JdbcTimes.getDateTime(rs, "created_at"));
    }
}