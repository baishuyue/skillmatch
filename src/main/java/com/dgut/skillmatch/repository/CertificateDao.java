package com.dgut.skillmatch.repository;

import com.dgut.skillmatch.database.ConnectionManager;
import com.dgut.skillmatch.model.Certificate;
import com.dgut.skillmatch.util.JdbcTimes;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;

/** 证书 DAO。 */
public class CertificateDao {
    private final ConnectionManager connectionManager;

    public CertificateDao(ConnectionManager connectionManager) {
        this.connectionManager = connectionManager;
    }

    public List<Certificate> listByStudent(long studentId) {
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT id, student_id, name, issuer, obtained_date, score "
                            + "FROM student_certificates WHERE student_id = ? ORDER BY obtained_date")) {
                ps.setLong(1, studentId);
                try (ResultSet rs = ps.executeQuery()) {
                    List<Certificate> list = new ArrayList<>();
                    while (rs.next()) {
                        list.add(map(rs));
                    }
                    return list;
                }
            }
        });
    }

    public long insert(Connection conn, long studentId, String name, String issuer,
                       String obtained, String score) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO student_certificates (student_id, name, issuer, obtained_date, score) "
                        + "VALUES (?, ?, ?, ?, ?)",
                Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, studentId);
            ps.setString(2, name);
            ps.setString(3, issuer);
            if (obtained == null || obtained.isBlank()) {
                ps.setNull(4, Types.DATE);
            } else {
                ps.setDate(4, java.sql.Date.valueOf(obtained));
            }
            ps.setString(5, score);
            ps.executeUpdate();
            try (ResultSet rs = ps.getGeneratedKeys()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    public void delete(Connection conn, long id) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "DELETE FROM student_certificates WHERE id = ?")) {
            ps.setLong(1, id);
            ps.executeUpdate();
        }
    }

    private static Certificate map(ResultSet rs) throws SQLException {
        return new Certificate(rs.getLong("id"), rs.getLong("student_id"),
                rs.getString("name"), rs.getString("issuer"),
                JdbcTimes.getDate(rs, "obtained_date"), rs.getString("score"));
    }
}