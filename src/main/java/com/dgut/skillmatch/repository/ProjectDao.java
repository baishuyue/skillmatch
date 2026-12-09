package com.dgut.skillmatch.repository;

import com.dgut.skillmatch.database.ConnectionManager;
import com.dgut.skillmatch.model.Project;
import com.dgut.skillmatch.util.JdbcTimes;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** 项目经历 DAO。 */
public class ProjectDao {
    private final ConnectionManager connectionManager;

    public ProjectDao(ConnectionManager connectionManager) {
        this.connectionManager = connectionManager;
    }

    public List<Project> listByStudent(long studentId) {
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT id, student_id, name, role, tech_stack, description, "
                            + "start_date, end_date, url FROM student_projects "
                            + "WHERE student_id = ? ORDER BY start_date DESC, id DESC")) {
                ps.setLong(1, studentId);
                try (ResultSet rs = ps.executeQuery()) {
                    List<Project> list = new ArrayList<>();
                    while (rs.next()) {
                        list.add(map(rs));
                    }
                    return list;
                }
            }
        });
    }

    public Optional<Project> findById(long id) {
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT id, student_id, name, role, tech_stack, description, "
                            + "start_date, end_date, url FROM student_projects WHERE id = ?")) {
                ps.setLong(1, id);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? Optional.of(map(rs)) : Optional.<Project>empty();
                }
            }
        });
    }

    public long insert(Connection conn, long studentId, String name, String role, String techStack,
                       String description, String start, String end, String url)
            throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO student_projects (student_id, name, role, tech_stack, description, "
                        + "start_date, end_date, url) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, studentId);
            ps.setString(2, name);
            ps.setString(3, role);
            ps.setString(4, techStack);
            ps.setString(5, description);
            setDate(ps, 6, start);
            setDate(ps, 7, end);
            ps.setString(8, url);
            ps.executeUpdate();
            try (ResultSet rs = ps.getGeneratedKeys()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    public void update(Connection conn, long id, String name, String role, String techStack,
                       String description, String start, String end, String url)
            throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE student_projects SET name = ?, role = ?, tech_stack = ?, description = ?, "
                        + "start_date = ?, end_date = ?, url = ? WHERE id = ?")) {
            ps.setString(1, name);
            ps.setString(2, role);
            ps.setString(3, techStack);
            ps.setString(4, description);
            setDate(ps, 5, start);
            setDate(ps, 6, end);
            ps.setString(7, url);
            ps.setLong(8, id);
            ps.executeUpdate();
        }
    }

    public void delete(Connection conn, long id) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "DELETE FROM student_projects WHERE id = ?")) {
            ps.setLong(1, id);
            ps.executeUpdate();
        }
    }

    private static void setDate(PreparedStatement ps, int index, String isoDate)
            throws SQLException {
        if (isoDate == null || isoDate.isBlank()) {
            ps.setNull(index, Types.DATE);
        } else {
            ps.setDate(index, java.sql.Date.valueOf(isoDate));
        }
    }

    private static Project map(ResultSet rs) throws SQLException {
        return new Project(rs.getLong("id"), rs.getLong("student_id"), rs.getString("name"),
                rs.getString("role"), rs.getString("tech_stack"), rs.getString("description"),
                JdbcTimes.getDate(rs, "start_date"), JdbcTimes.getDate(rs, "end_date"),
                rs.getString("url"));
    }
}