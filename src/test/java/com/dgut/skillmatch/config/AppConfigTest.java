package com.dgut.skillmatch.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 11.2 AppConfig / LlmConfig 用例(单元,无 DB、不发网)。
 * 字面值键(recommendation. 前缀)精确断言;占位符键(db. 前缀与 llm. 前缀)做宽松断言——
 * 环境变量可能覆盖占位默认值,防止 flaky。
 */
class AppConfigTest {

    // ------------------------------------------------------------ load / get

    @Test
    @DisplayName("load:classpath app.properties 可加载,字面值键精确读取")
    void loadClasspathProperties() {
        AppConfig config = AppConfig.load();
        assertEquals("3.0", config.get("recommendation.algorithm_version"),
                "algorithm_version 是字面值(预注册闸门结论:v3.0),无占位符");
        assertEquals("20", config.get("recommendation.top_n"), "top_n 字面值 20");
    }

    @Test
    @DisplayName("get:缺失键 null / 带默认值取默认")
    void getMissingKeyUsesDefault() {
        AppConfig config = AppConfig.load();
        assertEquals(null, config.get("no.such.key"), "缺失键返回 null");
        assertEquals("默认值", config.get("no.such.key", "默认值"));
    }

    // ------------------------------------------------------------ getInt / getBool

    @Test
    @DisplayName("getInt:缺失/非整数 → 默认值;合法整数 → 解析值")
    void getIntTruthTable() {
        AppConfig config = AppConfig.load();
        assertEquals(42, config.getInt("no.such.key", 42), "缺失键取默认");
        assertEquals(20, config.getInt("recommendation.top_n", 99), "字面整数 20");
        assertEquals(77, config.getInt("recommendation.algorithm_version", 77),
                "\"2.0\" 非整数 → 默认值");
    }

    @Test
    @DisplayName("getBool:缺失键取默认;非 true/1 一律 false")
    void getBoolTruthTable() {
        AppConfig config = AppConfig.load();
        assertTrue(config.getBool("no.such.key", true), "缺失键取默认 true");
        assertFalse(config.getBool("no.such.key", false), "缺失键取默认 false");
        assertFalse(config.getBool("recommendation.top_n", true),
                "\"20\" 不是 true/1 → false");
    }

    // ------------------------------------------------------------ 业务配置方法

    @Test
    @DisplayName("algorithmVersion/topN:3.0 / 20")
    void algorithmVersionAndTopN() {
        AppConfig config = AppConfig.load();
        assertEquals("3.0", config.algorithmVersion(), "v3.0 算法版本(预注册闸门结论)");
        assertEquals(20, config.topN());
    }

    @Test
    @DisplayName("dbConfig:URL 占位符已解析(不含 ${),用户/口令非 null")
    void dbConfigFromProperties() {
        AppConfig config = AppConfig.load();
        DbConfig db = config.dbConfig();
        assertNotNull(db.url(), "db.url 应有占位默认值");
        assertFalse(db.url().contains("${"), "占位符应已被解析展开");
        assertNotNull(db.user(), "db.user 非 null(默认 skillmatch 或环境变量)");
        assertNotNull(db.password(), "db.password 非 null(可为空串)");
    }

    @Test
    @DisplayName("llmConfig:组件非 null,超时/限额经 compact 构造修正后恒为正数")
    void llmConfigNotNullSafe() {
        AppConfig config = AppConfig.load();
        LlmConfig llm = config.llmConfig();
        assertNotNull(llm.baseUrl(), "null 经 compact 构造变为空串");
        assertNotNull(llm.apiKey());
        assertNotNull(llm.model());
        assertTrue(llm.timeoutSeconds() > 0,
                "占位默认 8 或环境变量覆盖值,经修正恒为正: " + llm.timeoutSeconds());
        assertTrue(llm.dailyLimit() > 0, "dailyLimit 恒为正: " + llm.dailyLimit());
    }

    @Test
    @DisplayName("占位符解析:db.url 不残留 ${ 语法")
    void placeholderResolved() {
        AppConfig config = AppConfig.load();
        String url = config.get("db.url");
        assertFalse(url.contains("${"), "resolve 应展开全部 ${VAR:default} 占位符");
        assertTrue(url.startsWith("jdbc:mysql://") || url.contains("jdbc:mysql://"),
                "URL 应指向 MySQL 连接串");
    }

    // ------------------------------------------------------------ LlmConfig 直测

    @Test
    @DisplayName("LlmConfig.ready:开关开且三参齐全 → true")
    void llmConfigReadyTrue() {
        LlmConfig ready = new LlmConfig(true,
                "http://127.0.0.1:8000/v1", "test-key", "test-model", 8, 20);
        assertTrue(ready.ready(), "enabled + 三参齐全 → ready");
    }

    @Test
    @DisplayName("LlmConfig.ready:开关关 / 任一参数空或空白 → false")
    void llmConfigReadyFalseBranches() {
        assertFalse(new LlmConfig(false, "http://x", "k", "m", 8, 20).ready(),
                "开关关闭 → 不 ready");
        assertFalse(new LlmConfig(true, "", "k", "m", 8, 20).ready(), "baseUrl 空 → 不 ready");
        assertFalse(new LlmConfig(true, "http://x", "", "m", 8, 20).ready(), "apiKey 空 → 不 ready");
        assertFalse(new LlmConfig(true, "http://x", "k", "", 8, 20).ready(), "model 空 → 不 ready");
        assertFalse(new LlmConfig(true, "   ", "k", "m", 8, 20).ready(),
                "baseUrl 空白串 isBlank → 不 ready");
    }

    @Test
    @DisplayName("LlmConfig compact 构造修正:null→空串;非正数→默认 8/20;正值保留")
    void llmConfigCompactNormalization() {
        LlmConfig fixed = new LlmConfig(true, null, null, null, 0, 0);
        assertEquals("", fixed.baseUrl(), "null → 空串");
        assertEquals("", fixed.apiKey(), "null → 空串");
        assertEquals("", fixed.model(), "null → 空串");
        assertEquals(8, fixed.timeoutSeconds(), "非正数 → 默认 8 秒");
        assertEquals(20, fixed.dailyLimit(), "非正数 → 默认 20 次");
        LlmConfig kept = new LlmConfig(true, "http://x", "k", "m", 30, 5);
        assertEquals(30, kept.timeoutSeconds(), "正值保留");
        assertEquals(5, kept.dailyLimit(), "正值保留");
        LlmConfig negative = new LlmConfig(true, "http://x", "k", "m", -3, -1);
        assertEquals(8, negative.timeoutSeconds(), "负值也修正为默认");
        assertEquals(20, negative.dailyLimit(), "负值也修正为默认");
    }
}