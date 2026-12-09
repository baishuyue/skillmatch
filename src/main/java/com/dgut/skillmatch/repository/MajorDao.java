package com.dgut.skillmatch.repository;

import com.dgut.skillmatch.database.ConnectionManager;
import com.dgut.skillmatch.model.Major;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** 专业字典 DAO(管理员可维护)。 */
public class MajorDao {
    private final ConnectionManager connectionManager;

    public MajorDao(ConnectionManager connectionManager) {
        this.connectionManager = connectionManager;
    }

    public List<Major> list() {
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT id, name, category FROM majors ORDER BY id");
                 ResultSet rs = ps.executeQuery()) {
                List<Major> list = new ArrayList<>();
                while (rs.next()) {
                    list.add(new Major(rs.getLong(1), rs.getString(2), rs.getString(3)));
                }
                return list;
            }
        });
    }

    public Optional<Major> findById(long id) {
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT id, name, category FROM majors WHERE id = ?")) {
                ps.setLong(1, id);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next()
                            ? Optional.of(new Major(rs.getLong(1), rs.getString(2), rs.getString(3)))
                            : Optional.<Major>empty();
                }
            }
        });
    }

    /** 同名检查(excludeId 供更新时排除自身,新增传 0)。 */
    public boolean existsByName(String name, long excludeId) {
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT COUNT(*) FROM majors WHERE name = ? AND id <> ?")) {
                ps.setString(1, name);
                ps.setLong(2, excludeId);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    return rs.getLong(1) > 0;
                }
            }
        });
    }

    public long insert(Connection conn, String name, String category) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO majors (name, category) VALUES (?, ?)",
                java.sql.Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, name);
            ps.setString(2, category);
            ps.executeUpdate();
            try (ResultSet rs = ps.getGeneratedKeys()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    public void update(Connection conn, long id, String name, String category) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE majors SET name = ?, category = ? WHERE id = ?")) {
            ps.setString(1, name);
            ps.setString(2, category);
            ps.setLong(3, id);
            ps.executeUpdate();
        }
    }
}