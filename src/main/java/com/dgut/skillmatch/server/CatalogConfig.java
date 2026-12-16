package com.dgut.skillmatch.server;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

import java.util.Map;
import java.util.Set;

/** 仅供本机合成数据试点，不继承桌面端、测试库 root 或 .env 的连接选项。 */
record CatalogConfig(int port, int databasePort, String database, String user, String password,
                     boolean browseEnabled) {
    private static final String PREFIX = "SKILLMATCH_CATALOG_";
    private static final Set<String> KEYS = Set.of("PORT", "DB_PORT", "DB_NAME", "DB_USER", "DB_PASSWORD",
            "BROWSE_ENABLED");

    CatalogConfig(int port, int databasePort, String database, String user, String password) {
        this(port, databasePort, database, user, password, false);
    }

    static CatalogConfig from(Map<String, String> env) {
        // 无主机、监听地址、完整 JDBC URL 或命令行覆盖入口；错误配置不静默忽略。
        for (String key : env.keySet()) {
            if (key.startsWith(PREFIX) && !KEYS.contains(key.substring(PREFIX.length()))) {
                throw new IllegalArgumentException("不支持的目录服务参数，请检查 SKILLMATCH_CATALOG_*");
            }
        }
        return new CatalogConfig(port(env, "PORT", "18081"), port(env, "DB_PORT", "3307"),
                env.getOrDefault(PREFIX + "DB_NAME", ""), env.getOrDefault(PREFIX + "DB_USER", ""),
                env.getOrDefault(PREFIX + "DB_PASSWORD", ""),
                switch (env.getOrDefault(PREFIX + "BROWSE_ENABLED", "false")) {
                    case "true" -> true;
                    case "false" -> false;
                    default -> throw new IllegalArgumentException(PREFIX + "BROWSE_ENABLED 只接受 true 或 false");
                });
    }

    CatalogConfig {
        if (!database.matches("skillmatch(?:_(?:ui|(?:test|demo|pilot)[a-z0-9_]{0,32}))?")) {
            throw new IllegalArgumentException("请指定本机合成数据的 SKILLMATCH_CATALOG_DB_NAME");
        }
        if (browseEnabled && !database.matches("skillmatch_(?:pilot|test)(?:_[a-z0-9]+)*")) {
            throw new IllegalArgumentException("浏览器试点仅限隔离的 skillmatch_pilot 或 skillmatch_test 库");
        }
        if (!user.matches("skillmatch_catalog(?:_[a-z0-9_]{1,12})?") || password.isBlank()) {
            throw new IllegalArgumentException("请提供目录专用只读账号 SKILLMATCH_CATALOG_DB_USER 和 DB_PASSWORD");
        }
        if (port == databasePort) throw new IllegalArgumentException("服务端口与数据库端口不能相同");
    }

    private static int port(Map<String, String> env, String key, String fallback) {
        String value = env.getOrDefault(PREFIX + key, fallback);
        if (!value.matches("[1-9][0-9]{3,4}") || Integer.parseInt(value) < 1024 || Integer.parseInt(value) > 65535) {
            throw new IllegalArgumentException(PREFIX + key + " 应在 1024–65535 之间");
        }
        return Integer.parseInt(value);
    }

    HikariDataSource open() {
        var config = new HikariConfig();
        config.setJdbcUrl("jdbc:mysql://127.0.0.1:" + databasePort + "/" + database
                + "?sslMode=REQUIRED&characterEncoding=UTF-8&connectTimeout=1500&socketTimeout=2500");
        config.setUsername(user);
        config.setPassword(password);
        config.setReadOnly(true);
        config.setMaximumPoolSize(CatalogReads.PARALLEL);
        config.setMinimumIdle(0);
        config.setConnectionTimeout(1800);
        config.setValidationTimeout(1000);
        // 即使数据库暂时不可用，进程仍可报告 liveness。实际 SQL 通过才能 ready。
        config.setInitializationFailTimeout(-1);
        return new HikariDataSource(config);
    }

    @Override
    public String toString() {
        return "CatalogConfig[port=" + port + "]";
    }
}
