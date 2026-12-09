package com.dgut.skillmatch.repository;

import com.dgut.skillmatch.database.ConnectionManager;
import com.dgut.skillmatch.model.JobCategory;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** 岗位类别字典 DAO(管理员可维护)。 */
public class JobCategoryDao {
    private final ConnectionManager connectionManager;

    public JobCategoryDao(ConnectionManager connectionManager) {
        this.connectionManager = connectionManager;
    }

    public List<JobCategory> list() {
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT id, name, description FROM job_categories ORDER BY id");
                 ResultSet rs = ps.executeQuery()) {
                List<JobCategory> list = new ArrayList<>();
                while (rs.next()) {
                    list.add(new JobCategory(rs.getLong(1), rs.getString(2), rs.getString(3)));
                }
                return list;
            }
        });
    }

    public Optional<JobCategory> findById(long id) {
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT id, name, description FROM job_categories WHERE id = ?")) {
                ps.setLong(1, id);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next()
                            ? Optional.of(new JobCategory(rs.getLong(1), rs.getString(2), rs.getString(3)))
                            : Optional.<JobCategory>empty();
                }
            }
        });
    }

    /** 同名检查(excludeId 供更新时排除自身,新增传 0)。 */
    public boolean existsByName(String name, long excludeId) {
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT COUNT(*) FROM job_categories WHERE name = ? AND id <> ?")) {
                ps.setString(1, name);
                ps.setLong(2, excludeId);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    return rs.getLong(1) > 0;
                }
            }
        });
    }

    public long insert(Connection conn, String name, String description) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO job_categories (name, description) VALUES (?, ?)",
                Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, name);
            ps.setString(2, description);
            ps.executeUpdate();
            try (ResultSet rs = ps.getGeneratedKeys()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    public void update(Connection conn, long id, String name, String description)
            throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE job_categories SET name = ?, description = ? WHERE id = ?")) {
            ps.setString(1, name);
            ps.setString(2, description);
            ps.setLong(3, id);
            ps.executeUpdate();
        }
    }
}