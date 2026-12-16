package com.dgut.skillmatch.service;

import com.dgut.skillmatch.access.StudentAccessPolicy;
import com.dgut.skillmatch.exception.AuthenticationException;
import com.dgut.skillmatch.exception.AuthorizationException;
import com.dgut.skillmatch.model.AccessLevel;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.model.UserStatus;

import java.sql.Connection;
import java.sql.SQLException;

/**
 * 生成推荐的最后一道写入检查。按账号、目标档案、本人归属的顺序锁读，
 * 使用写入事务的连接，锁由 TransactionManager 在提交或回滚时释放。
 * 只验证写入权限，不重新读取策略或计算推荐。
 */
final class GenerationWriteGuard {
    private GenerationWriteGuard() {}

    static void check(Connection conn, Session actor, long studentId) throws SQLException {
        if (actor == null) throw new AuthenticationException("AUTH-003", "请先登录");
        if (conn.getAutoCommit()) throw new SQLException("推荐写入检查必须在事务中执行");

        requireCurrentActor(conn, actor);
        boolean shared;
        try (var ps = conn.prepareStatement(
                "SELECT share_with_advisor FROM students WHERE id = ? FOR SHARE")) {
            ps.setLong(1, studentId);
            try (var rs = ps.executeQuery()) {
                if (!rs.next()) throw denied();
                shared = rs.getInt(1) == 1;
            }
        }
        boolean owner = actor.role() == Role.STUDENT && ownsOnly(conn, actor.userId(), studentId);
        var target = new StudentAccessPolicy.Target(true, owner, shared);
        if (!StudentAccessPolicy.allows(actor.role(), AccessLevel.GENERATE, target)) throw denied();
    }

    private static void requireCurrentActor(Connection conn, Session actor) throws SQLException {
        try (var ps = conn.prepareStatement(
                "SELECT status, role, username FROM users WHERE id = ? FOR SHARE")) {
            ps.setLong(1, actor.userId());
            try (var rs = ps.executeQuery()) {
                if (!rs.next()) throw new AuthenticationException("AUTH-003", "请先登录");
                if (!UserStatus.ACTIVE.name().equals(rs.getString(1))) {
                    throw new AuthenticationException("AUTH-002", "账号被禁用");
                }
                if (actor.role() == null || !actor.role().name().equals(rs.getString(2))
                        || (actor.role() == Role.ADMIN
                        && (actor.username() == null || !actor.username().equals(rs.getString(3))))) {
                    throw new AuthorizationException("AUTH-004", "账号权限已变更，请重新登录");
                }
            }
        }
    }

    // 标准库有 UNIQUE(user_id)。若旧库出现一人多档，不依赖无序的“第一行”授权。
    private static boolean ownsOnly(Connection conn, long userId, long studentId) throws SQLException {
        try (var ps = conn.prepareStatement(
                "SELECT id FROM students WHERE user_id = ? LIMIT 2 FOR SHARE")) {
            ps.setLong(1, userId);
            try (var rs = ps.executeQuery()) {
                return rs.next() && rs.getLong(1) == studentId && !rs.next();
            }
        }
    }

    private static AuthorizationException denied() {
        return new AuthorizationException("AUTH-005", "你没有权限查看该学生的信息");
    }
}
