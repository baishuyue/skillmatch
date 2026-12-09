package com.dgut.skillmatch.repository;

import com.dgut.skillmatch.database.ConnectionManager;
import com.dgut.skillmatch.model.AuthUser;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.model.User;
import com.dgut.skillmatch.model.UserStatus;
import com.dgut.skillmatch.util.ValidationUtils;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * 用户 DAO(登录、注册、管理员用户管理)。全部使用 PreparedStatement。
 * 管理员页的关键字搜索走 LIKE 转义(4.2)。
 */
public class UserDao {
    private final ConnectionManager connectionManager;

    public UserDao(ConnectionManager connectionManager) {
        this.connectionManager = connectionManager;
    }

    /** 登录用:取口令哈希。只在认证链路使用。 */
    public Optional<AuthUser> findAuthByUsername(String username) {
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT id, username, password_hash, role, real_name, status "
                            + "FROM users WHERE username = ?")) {
                ps.setString(1, username);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) {
                        return Optional.<AuthUser>empty();
                    }
                    return Optional.of(new AuthUser(
                            rs.getLong("id"), rs.getString("username"),
                            rs.getString("password_hash"),
                            Role.valueOf(rs.getString("role")),
                            rs.getString("real_name"),
                            UserStatus.valueOf(rs.getString("status"))));
                }
            }
        });
    }

    public Optional<User> findById(long id) {
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT id, username, role, real_name, phone, email, status "
                            + "FROM users WHERE id = ?")) {
                ps.setLong(1, id);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? Optional.of(mapUser(rs)) : Optional.<User>empty();
                }
            }
        });
    }

    public boolean existsByUsername(String username) {
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT COUNT(*) FROM users WHERE username = ?")) {
                ps.setString(1, username);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    return rs.getLong(1) > 0;
                }
            }
        });
    }

    public long insert(Connection conn, String username, String passwordHash, Role role,
                       String realName, String phone, String email) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO users (username, password_hash, role, real_name, phone, email, status) "
                        + "VALUES (?, ?, ?, ?, ?, ?, 'ACTIVE')",
                Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, username);
            ps.setString(2, passwordHash);
            ps.setString(3, role.name());
            ps.setString(4, realName);
            ps.setString(5, phone);
            ps.setString(6, email);
            ps.executeUpdate();
            try (ResultSet rs = ps.getGeneratedKeys()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    public void updateStatus(Connection conn, long userId, UserStatus status) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE users SET status = ? WHERE id = ?")) {
            ps.setString(1, status.name());
            ps.setLong(2, userId);
            ps.executeUpdate();
        }
    }

    /** 管理员用户管理列表:按角色/状态过滤 + 用户名、姓名关键字。 */
    public List<User> list(String roleFilter, String statusFilter, String keyword) {
        StringBuilder sql = new StringBuilder(
                "SELECT id, username, role, real_name, phone, email, status FROM users WHERE 1=1");
        List<Object> params = new ArrayList<>();
        if (roleFilter != null && !roleFilter.isBlank()) {
            sql.append(" AND role = ?");
            params.add(roleFilter.toUpperCase(Locale.ROOT));
        }
        if (statusFilter != null && !statusFilter.isBlank()) {
            sql.append(" AND status = ?");
            params.add(statusFilter.toUpperCase(Locale.ROOT));
        }
        if (keyword != null && !keyword.isBlank()) {
            sql.append(" AND (username LIKE ? ESCAPE '\\\\' OR real_name LIKE ? ESCAPE '\\\\')");
            String like = "%" + ValidationUtils.escapeLike(keyword.trim()) + "%";
            params.add(like);
            params.add(like);
        }
        sql.append(" ORDER BY id");
        String finalSql = sql.toString();
        return connectionManager.withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(finalSql)) {
                for (int i = 0; i < params.size(); i++) {
                    ps.setObject(i + 1, params.get(i));
                }
                try (ResultSet rs = ps.executeQuery()) {
                    List<User> users = new ArrayList<>();
                    while (rs.next()) {
                        users.add(mapUser(rs));
                    }
                    return users;
                }
            }
        });
    }

    /** 看板:各角色人数。 */
    public Map<Role, Integer> countByRole() {
        return connectionManager.withConn(conn -> {
            Map<Role, Integer> counts = new EnumMap<>(Role.class);
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT role, COUNT(*) FROM users GROUP BY role");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    counts.put(Role.valueOf(rs.getString(1)), rs.getInt(2));
                }
            }
            return counts;
        });
    }

    private static User mapUser(ResultSet rs) throws SQLException {
        return new User(rs.getLong("id"), rs.getString("username"),
                Role.valueOf(rs.getString("role")), rs.getString("real_name"),
                rs.getString("phone"), rs.getString("email"),
                UserStatus.valueOf(rs.getString("status")));
    }
}