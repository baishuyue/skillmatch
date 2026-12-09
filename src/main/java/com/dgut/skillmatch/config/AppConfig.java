package com.dgut.skillmatch.config;

import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 应用配置加载器(12.4):读 app.properties,
 * 支持 ${ENV_VAR:defaultValue} 占位符 —— 先取进程环境变量,取不到用默认值。
 * 敏感值(口令、API Key)永远来自 .env → 进程环境变量,不写入配置文件。
 */
public final class AppConfig {
    private static final Pattern PLACEHOLDER = Pattern.compile("\\$\\{([A-Za-z0-9_]+):([^}]*)}");
    private final Properties props = new Properties();

    public static AppConfig load() {
        AppConfig config = new AppConfig();
        try (InputStream in = AppConfig.class.getResourceAsStream("/app.properties")) {
            if (in == null) {
                throw new IllegalStateException("classpath 缺少 app.properties");
            }
            config.props.load(in);
        } catch (IOException e) {
            throw new IllegalStateException("读取 app.properties 失败", e);
        }
        return config;
    }

    public String get(String key) {
        String raw = props.getProperty(key);
        if (raw == null) {
            return null;
        }
        return resolve(raw);
    }

    public String get(String key, String defaultValue) {
        String v = get(key);
        return v == null ? defaultValue : v;
    }

    public int getInt(String key, int defaultValue) {
        String v = get(key);
        try {
            return v == null || v.isBlank() ? defaultValue : Integer.parseInt(v.trim());
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    public boolean getBool(String key, boolean defaultValue) {
        String v = get(key);
        if (v == null || v.isBlank()) {
            return defaultValue;
        }
        return "true".equalsIgnoreCase(v.trim()) || "1".equals(v.trim());
    }

    /** 递归解析 ${VAR:default};环境变量缺失时允许默认值为空。 */
    private String resolve(String raw) {
        Matcher m = PLACEHOLDER.matcher(raw);
        StringBuilder sb = new StringBuilder();
        int last = 0;
        while (m.find()) {
            String var = m.group(1);
            String def = m.group(2);
            String env = System.getenv(var);
            String value = env != null ? env : def;
            sb.append(raw, last, m.start()).append(value);
            last = m.end();
        }
        sb.append(raw.substring(last));
        return sb.toString();
    }

    public DbConfig dbConfig() {
        return new DbConfig(get("db.url"), get("db.user"), get("db.password"),
                getInt("db.pool.max_size", 10));
    }

    public LlmConfig llmConfig() {
        return new LlmConfig(getBool("llm.enabled", false),
                get("llm.base_url", ""), get("llm.api_key", ""), get("llm.model", ""),
                getInt("llm.timeout_seconds", 8), getInt("llm.daily_limit", 20));
    }

    public String algorithmVersion() {
        return get("recommendation.algorithm_version", "1.0");
    }

    public int topN() {
        return getInt("recommendation.top_n", 20);
    }
}