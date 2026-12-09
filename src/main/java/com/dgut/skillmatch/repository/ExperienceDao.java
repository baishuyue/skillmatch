package com.dgut.skillmatch.repository;

import com.dgut.skillmatch.database.ConnectionManager;
import com.dgut.skillmatch.model.Experience;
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

/** 实习/工作经历 DAO。 */
public class ExperienceDao {
    private final ConnectionManager connectionManager;

    public ExperienceDao(ConnectionManager connectionManager) {
        this.connectionManager = connectionManager;
    }

    public List<Experience> listByStudent(long studentId) {
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT id, student_id, company, position, start_date, end_date, description "
                            + "FROM student_experiences WHERE student_id = ? "
                            + "ORDER BY start_date DESC, id DESC")) {
                ps.setLong(1, studentId);
                try (ResultSet rs = ps.executeQuery()) {
                    List<Experience> list = new ArrayList<>();
                    while (rs.next()) {
                        list.add(map(rs));
                    }
                    return list;
                }
            }
        });
    }

    public Optional<Experience> findById(long id) {
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT id, student_id, company, position, start_date, end_date, description "
                            + "FROM student_experiences WHERE id = ?")) {
                ps.setLong(1, id);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? Optional.of(map(rs)) : Optional.<Experience>empty();
                }
            }
        });
    }

    public long insert(Connection conn, long studentId, String company, String position,
                       String start, String end, String description) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO student_experiences (student_id, company, position, start_date, "
                        + "end_date, description) VALUES (?, ?, ?, ?, ?, ?)",
                Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, studentId);
            ps.setString(2, company);
            ps.setString(3, position);
            setDate(ps, 4, start);
            setDate(ps, 5, end);
            ps.setString(6, description);
            ps.executeUpdate();
            try (ResultSet rs = ps.getGeneratedKeys()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    public void update(Connection conn, long id, String company, String position,
                        String start, String end, String description) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE student_experiences SET company = ?, position = ?, start_date = ?, "
                        + "end_date = ?, description = ? WHERE id = ?")) {
            ps.setString(1, company);
            ps.setString(2, position);
            setDate(ps, 3, start);
            setDate(ps, 4, end);
            ps.setString(5, description);
            ps.setLong(6, id);
            ps.executeUpdate();
        }
    }

    public void delete(Connection conn, long id) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "DELETE FROM student_experiences WHERE id = ?")) {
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

    private static Experience map(ResultSet rs) throws SQLException {
        return new Experience(rs.getLong("id"), rs.getLong("student_id"),
                rs.getString("company"), rs.getString("position"),
                JdbcTimes.getDate(rs, "start_date"), JdbcTimes.getDate(rs, "end_date"),
                rs.getString("description"));
    }
}