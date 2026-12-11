package com.dgut.skillmatch.config;

import com.dgut.skillmatch.recommendation.AlgorithmVersion;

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
        // P9 §3.1 #2:算法版本只允许可选值,未知值启动即报错(不静默跑错引擎)。
        config.validateAlgorithmVersion();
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

    public double getDouble(String key, double defaultValue) {
        String v = get(key);
        try {
            return v == null || v.isBlank() ? defaultValue : Double.parseDouble(v.trim());
        } catch (NumberFormatException e) {
            return defaultValue;
        }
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

    /** 配置默认算法版本(P9 预注册闸门结论:默认 3.0;load 时已验证为可选值之一)。 */
    public String algorithmVersion() {
        return AlgorithmVersion.fromCode(get("recommendation.algorithm_version", "3.0")).code();
    }

    public int topN() {
        return getInt("recommendation.top_n", 20);
    }

    // ---- P9:2.1 / 3.0 算法参数 ----

    /** v2.1 缺口惩罚系数(P9 §3.2):skillScore −= gap_penalty×(1−必需覆盖率),默认 5,≤0 关闭。 */
    public double gapPenalty() {
        return getDouble("recommendation.gap_penalty", 5.0);
    }

    /** v2.1 MMR 多样性重排开关(默认开;只重排 Top-N,Top-1 恒不变)。 */
    public boolean mmrEnabled() {
        return getBool("recommendation.mmr", true);
    }

    /** v4.0 学习排序开关(默认开;关闭 → 回退 v3.0,图谱不可用再回退 v2.0)。 */
    public boolean ltrEnabled() {
        return getBool("recommendation.ltr", true);
    }

    /**
     * v4.0 模型文件路径(可选;-Dskillmatch.ltr.model=路径 优先)。
     * 未配置或文件缺失/无效时走模型回退链(设计 §9.4)。
     */
    public String ltrModelPath() {
        return get("recommendation.ltr_model", "");
    }

    /** v3.0 技能图谱开关(默认开;图谱不满足就绪条件或加载异常时整体回退 v2.0)。 */
    public boolean graphEnabled() {
        return getBool("graph.enabled", true);
    }

    /** v3.0 图谱技能分权重(设计 §5.4:45×(0.7×精确覆盖+0.3×图谱覆盖)),默认 0.3。 */
    public double graphWeight() {
        return getDouble("graph.weight", 0.3);
    }

    /** v3.0 PPR 阻尼系数(设计 §5.2),默认 0.85。 */
    public double pprDamping() {
        return getDouble("graph.ppr.damping", 0.85);
    }

    /** v3.0 PPR 最大迭代数(设计 §5.2:L1 距离未收敛即停的上限),默认 50。 */
    public int pprMaxIterations() {
        return getInt("graph.ppr.max_iterations", 50);
    }

    /** v3.0 PPR 收敛阈值(L1 距离小于该值即停),默认 1e-6。 */
    public double pprTolerance() {
        return getDouble("graph.ppr.tolerance", 0.000001);
    }

    /**
     * 校验 recommendation.algorithm_version(P9 §3.1 #2):
     * 未知版本 → IllegalStateException(报错列出可选值),启动即失败而非静默跑错引擎。
     */
    private void validateAlgorithmVersion() {
        try {
            algorithmVersion();
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException(
                    "app.properties 的 recommendation.algorithm_version 不合法:" + e.getMessage(), e);
        }
    }
}