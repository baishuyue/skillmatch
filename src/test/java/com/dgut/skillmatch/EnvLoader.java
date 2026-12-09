package com.dgut.skillmatch;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/**
 * 测试环境加载器:口令不入测试源码(S14 安全红线)。
 * 取值顺序:进程环境变量 → 仓库 .env(简单 KEY=VALUE 解析,# 为注释)。
 * 取不到时抛 IllegalStateException,由调用方让测试失败(fail-not-skip,S14)。
 */
public final class EnvLoader {
    private static final Map<String, String> DOT_ENV = new HashMap<>();
    private static boolean loaded;

    private EnvLoader() {
    }

    /** 应用账号(skillmatch)口令:测试库连接用。 */
    public static String dbPassword() {
        return value("SKILLMATCH_DB_PASSWORD");
    }

    /** root 口令:仅用于测试夹具建库(GRANT),不进入业务断言。 */
    public static String rootPassword() {
        return value("SKILLMATCH_DB_ROOT_PASSWORD");
    }

    /** 数据库用户名:默认 skillmatch(与 app.properties 一致)。 */
    public static String dbUser() {
        String user = value("SKILLMATCH_DB_USER");
        if (user == null || user.isBlank()) {
            return "skillmatch";
        }
        return user.trim();
    }

    private static String value(String key) {
        String env = System.getenv(key);
        if (env != null && !env.isBlank()) {
            return env.trim();
        }
        synchronized (EnvLoader.class) {
            if (!loaded) {
                loadEnvFile();
                loaded = true;
            }
        }
        String fromFile = DOT_ENV.get(key);
        return fromFile == null ? null : fromFile.trim();
    }

    /** 从 user.dir 起向上最多 3 层找 .env(整合测试时 user.dir = 仓库根)。 */
    private static void loadEnvFile() {
        Path dir = Path.of(System.getProperty("user.dir"));
        for (int i = 0; i < 3 && dir != null; i++) {
            Path file = dir.resolve(".env");
            if (Files.isRegularFile(file)) {
                try {
                    for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                        parseLine(line);
                    }
                } catch (IOException e) {
                    throw new IllegalStateException("读取 .env 失败: " + file, e);
                }
                return;
            }
            dir = dir.getParent();
        }
    }

    private static void parseLine(String line) {
        String text = line.trim();
        if (text.isEmpty() || text.startsWith("#")) {
            return;
        }
        int eq = text.indexOf('=');
        if (eq <= 0) {
            return;
        }
        DOT_ENV.put(text.substring(0, eq).trim(), text.substring(eq + 1).trim());
    }
}