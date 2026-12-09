package com.dgut.skillmatch.config;

/**
 * 数据库连接配置(值来自 AppConfig,口令只经环境变量注入)。
 */
public record DbConfig(String url, String user, String password, int poolMaxSize) {
    public DbConfig {
        if (url == null || url.isBlank()) {
            throw new IllegalStateException("db.url 未配置");
        }
        if (user == null || user.isBlank()) {
            throw new IllegalStateException("db.user 未配置");
        }
        if (password == null) {
            password = "";
        }
    }
}