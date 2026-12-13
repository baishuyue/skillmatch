package com.dgut.skillmatch.util;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

/**
 * 业务 DATETIME 表示北京时间的墙上刻度,不是 UTC 时间戳。
 * 直接使用 JDBC 4.2 的 LocalDateTime 映射,不经过 JVM 默认时区
 * (如海外 Windows 的夏令时跳变)。MySQL 连接也使用这一固定偏移。
 */
public final class JdbcTimes {
    public static final ZoneOffset BUSINESS_OFFSET = ZoneOffset.ofHours(8);

    private JdbcTimes() {
    }

    public static LocalDateTime now() {
        return LocalDateTime.now(BUSINESS_OFFSET);
    }

    public static LocalDateTime getDateTime(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, LocalDateTime.class);
    }

    public static LocalDate getDate(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, LocalDate.class);
    }
}