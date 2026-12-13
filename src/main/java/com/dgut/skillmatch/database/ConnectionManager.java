package com.dgut.skillmatch.database;

import com.dgut.skillmatch.config.DbConfig;
import com.dgut.skillmatch.util.JdbcTimes;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

import java.sql.Connection;
import java.sql.SQLException;

/**
 * 连接池管理(HikariCP)。
 * 读操作:DAO 直接 withConn 从池里拿自动提交连接;
 * 写操作:TransactionManager 手动关闭自动提交后管理事务(D.10)。
 */
public final class ConnectionManager implements AutoCloseable {
    private final HikariDataSource dataSource;

    public ConnectionManager(DbConfig config) {
        HikariConfig hikari = new HikariConfig();
        hikari.setJdbcUrl(config.url());
        hikari.setUsername(config.user());
        hikari.setPassword(config.password());
        hikari.setMaximumPoolSize(Math.max(1, config.poolMaxSize()));
        hikari.setMinimumIdle(Math.min(2, Math.max(1, config.poolMaxSize())));
        hikari.setPoolName("skillmatch-pool");
        hikari.setConnectionTimeout(5_000);
        // DATETIME 不带时区,业务日界固定为 UTC+8。serverTimezone=... 本身不会改变
        // MySQL 会话 NOW()/CURDATE();使用数值偏移也不依赖服务器加载时区名称表。
        hikari.setConnectionInitSql("SET SESSION time_zone = '" + JdbcTimes.BUSINESS_OFFSET + "'");
        // 同步兼容旧调用方以 java.sql.Timestamp 表示墙上刻度,不转换为另一个时区的瞬时值。
        hikari.addDataSourceProperty("preserveInstants", "false");
        hikari.addDataSourceProperty("cachePrepStmts", "true");
        hikari.addDataSourceProperty("prepStmtCacheSize", "250");
        hikari.addDataSourceProperty("prepStmtCacheSqlLimit", "2048");
        this.dataSource = new HikariDataSource(hikari);
    }

    /** 从池中取连接(读路径用,保持自动提交)。 */
    public Connection getConnection() throws SQLException {
        return dataSource.getConnection();
    }

    /** 只读操作模板:异常时的 SQLException 由调用方决定包装方式。 */
    public <T> T withConn(SqlFunction<Connection, T> fn) {
        try (Connection conn = dataSource.getConnection()) {
            return fn.apply(conn);
        } catch (SQLException e) {
            throw new com.dgut.skillmatch.exception.DataAccessException("系统繁忙,请稍后重试", e);
        }
    }

    public void withConn(SqlConsumer<Connection> fn) {
        try (Connection conn = dataSource.getConnection()) {
            fn.accept(conn);
        } catch (SQLException e) {
            throw new com.dgut.skillmatch.exception.DataAccessException("系统繁忙,请稍后重试", e);
        }
    }

    public boolean isClosed() {
        return dataSource.isClosed();
    }

    @Override
    public void close() {
        if (!dataSource.isClosed()) {
            dataSource.close();
        }
    }

    @FunctionalInterface
    public interface SqlFunction<T, R> {
        R apply(T t) throws SQLException;
    }

    @FunctionalInterface
    public interface SqlConsumer<T> {
        void accept(T t) throws SQLException;
    }
}