package com.dgut.skillmatch.service;

import com.dgut.skillmatch.exception.AuthorizationException;
import com.dgut.skillmatch.recommendation.RecommendationPolicy;

import java.sql.Connection;
import java.sql.SQLException;

/** 仅供服务内部使用。无配置行表示首次使用，读取默认值不触发写库。 */
final class RecommendationPolicyStore {
    private RecommendationPolicyStore() {}

    static RecommendationPolicy current(Connection connection) throws SQLException {
        try (var ps = connection.prepareStatement("SELECT policy_code FROM recommendation_policy WHERE id = 1");
             var rs = ps.executeQuery()) {
            return rs.next() ? RecommendationPolicy.fromCode(rs.getString(1)) : RecommendationPolicy.E1;
        }
    }

    static void save(Connection connection, Session admin, RecommendationPolicy policy) throws SQLException {
        // 重新核对并锁定账号，禁用/改角色不能穿透事务；不放宽任何学生数据授权。
        try (var check = connection.prepareStatement("""
                SELECT username FROM users WHERE id = ? AND role = 'ADMIN' AND status = 'ACTIVE' FOR SHARE
                """)) {
            check.setLong(1, admin.userId());
            try (var rs = check.executeQuery()) {
                if (!rs.next() || !rs.getString(1).equals(admin.username())) {
                    throw new AuthorizationException("AUTH-004", "没有权限执行此操作");
                }
            }
        }
        try (var ps = connection.prepareStatement("""
                INSERT INTO recommendation_policy (id, policy_code) VALUES (1, ?)
                ON DUPLICATE KEY UPDATE policy_code = ?
                """)) {
            ps.setString(1, policy.code());
            ps.setString(2, policy.code());
            ps.executeUpdate();
        }
    }
}
