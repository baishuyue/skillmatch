package com.dgut.skillmatch.database;

import com.dgut.skillmatch.exception.BusinessException;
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
            boolean oldAutoCommit = conn.getAutoCommit();
            conn.setAutoCommit(false);
            try {
                T result = callback.doInTransaction(conn);
                conn.commit();
                return result;
            } catch (BusinessException e) {
                rollbackQuietly(conn);
                throw e;
            } catch (SQLException e) {
                rollbackQuietly(conn);
                throw new DataAccessException("系统繁忙,请稍后重试", e);
            } catch (RuntimeException e) {
                rollbackQuietly(conn);
                throw e;
            } finally {
                conn.setAutoCommit(oldAutoCommit);
            }
        } catch (SQLException e) {
            throw new DataAccessException("系统繁忙,请稍后重试", e);
        }
    }

    private void rollbackQuietly(Connection conn) {
        try {
            conn.rollback();
        } catch (SQLException ignored) {
            // 回滚失败不掩盖原始异常
        }
    }
}