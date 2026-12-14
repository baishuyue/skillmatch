package com.dgut.skillmatch.service;

import com.dgut.skillmatch.database.ConnectionManager;
import com.dgut.skillmatch.database.DatabaseInspector;
import com.dgut.skillmatch.exception.AuthenticationException;
import com.dgut.skillmatch.exception.AuthorizationException;
import com.dgut.skillmatch.exception.DataAccessException;
import com.dgut.skillmatch.model.Role;

import java.sql.SQLException;
import java.sql.SQLTimeoutException;
import java.sql.SQLTransientConnectionException;

/** 仅限未进入学生工作区的管理员；每次读取均核对库内账号，不能只依赖会话角色。 */
public final class DatabaseMonitorService {
    private final DatabaseInspector inspector;

    public DatabaseMonitorService(ConnectionManager db) {
        this.inspector = new DatabaseInspector(db);
    }

    public DatabaseInspector.Snapshot inspect(Session session, Long targetStudentId) {
        if (session == null) throw new AuthenticationException("AUTH-003", "请先登录");
        if (session.role() != Role.ADMIN || targetStudentId != null) throw denied();
        try {
            return inspector.inspect(session.userId(), session.username())
                    .orElseThrow(DatabaseMonitorService::denied);
        } catch (SQLTimeoutException | SQLTransientConnectionException timeout) {
            throw new DataAccessException("连接或查询超时，请稍后重试。", null);
        } catch (SQLException ex) {
            // 保留可采取的操作，不向客户端传递连接串、数据库账号或原始异常。
            String text = switch (ex.getSQLState() == null ? "" : ex.getSQLState()) {
                case "42S02", "42S22", "42000", "28000" -> "请核对受管库迁移和读取权限后重试。";
                default -> "无法读取数据库，请检查数据库服务和网络后重试。";
            };
            throw new DataAccessException(text, null);
        }
    }

    private static AuthorizationException denied() {
        return new AuthorizationException("AUTH-004", "仅启用中的管理员可在管理工作区查看数据库。");
    }
}
