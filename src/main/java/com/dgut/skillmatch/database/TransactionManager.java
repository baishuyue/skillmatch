package com.dgut.skillmatch.database;

import com.dgut.skillmatch.exception.DataAccessException;

import java.sql.Connection;
import java.sql.SQLException;

/**
 * 编程式事务管理(D.10):
 * - BusinessException 及其子类(含 AUTH/VAL)只回滚、不包装,原样上抛,
 *   保证界面拿到准确的业务提示;(修复交接包「已知问题 #2」)
 * - SQLException 包装为 DataAccessException(DB-001);
 * - 其他 RuntimeException 视为程序缺陷:回滚后原样抛出,UI 统一提示 SYS-001。
 */
public final class TransactionManager {
    private final ConnectionManager connectionManager;

    public TransactionManager(ConnectionManager connectionManager) {
        this.connectionManager = connectionManager;
    }

    /** 只读连接管理器(服务层事务外读取用,如 v3.0 图谱加载)。 */
    public ConnectionManager connectionManager() {
        return connectionManager;
    }

    @FunctionalInterface
    public interface TransactionCallback<T> {
        T doInTransaction(Connection conn) throws SQLException;
    }

    public <T> T inTransaction(TransactionCallback<T> callback) {
        try (Connection conn = connectionManager.getConnection()) {
            return onConnection(conn, callback);
        } catch (SQLException e) {
            throw new DataAccessException("系统繁忙,请稍后重试", e);
        }
    }

    /** 复用启动锁所在连接;只接收本层新借出的自动提交连接。 */
    static <T> T onConnection(Connection conn, TransactionCallback<T> callback) throws SQLException {
        if (!conn.getAutoCommit()) {
            throw new IllegalStateException("不能接管已打开的事务");
        }
        conn.setAutoCommit(false);
        try {
            T result = callback.doInTransaction(conn);
            conn.commit();
            return result;
        } catch (SQLException | RuntimeException | Error failure) {
            try {
                conn.rollback();
            } catch (SQLException rollbackError) {
                failure.addSuppressed(rollbackError);
            }
            throw failure;
        }
        // 由 Hikari 归还短连接时还原状态。回滚失败时 setAutoCommit(true) 会意外提交未完成的写入。
    }
}
