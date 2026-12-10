package com.dgut.skillmatch.recommendation;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 11.2 技能名归一化用例(v2.0 算法设计 §4.1/§6.3 步骤 3,纯单元无 I/O)。
 * 口径:小写 → 去空格/连字符/下划线/句点 → 别名表
 * (springboot→spring boot、vuejs→vue、nodejs→node.js)。
 */
class SkillNormalizerTest {

    @Test
    @DisplayName("1 Spring Boot 家族:规范名/无空格/驼峰/连字符写法互相等价")
    void springBootFamilyEquivalent() {
        String canonical = SkillNormalizer.normalizeSkill("Spring Boot");
        assertEquals(canonical, SkillNormalizer.normalizeSkill("springboot"),
                "\"Spring Boot\" 与 \"springboot\" 应视为同一技能");
        assertEquals(canonical, SkillNormalizer.normalizeSkill("SpringBoot"));
        assertEquals(canonical, SkillNormalizer.normalizeSkill("spring boot"));
        assertEquals(canonical, SkillNormalizer.normalizeSkill("Spring-Boot"),
                "连字符写法也应等价");
        assertEquals("spring boot", canonical, "Spring Boot 归一化结果为 \"spring boot\"");
    }

    @Test
    @DisplayName("2 Vue 家族:Vue / Vue.js / vuejs 互相等价")
    void vueFamilyEquivalent() {
        String canonical = SkillNormalizer.normalizeSkill("Vue");
        assertEquals(canonical, SkillNormalizer.normalizeSkill("Vue.js"),
                "\"Vue\" 与 \"Vue.js\" 应视为同一技能(句点一并去除)");
        assertEquals(canonical, SkillNormalizer.normalizeSkill("vuejs"));
        assertEquals(canonical, SkillNormalizer.normalizeSkill("vue_js"),
                "下划线写法也应等价");
        assertEquals("vue", canonical);
    }

    @Test
    @DisplayName("3 Node.js 家族:Node.js / NodeJS / nodejs 互相等价")
    void nodeFamilyEquivalent() {
        String canonical = SkillNormalizer.normalizeSkill("Node.js");
        assertEquals(canonical, SkillNormalizer.normalizeSkill("nodejs"));
        assertEquals(canonical, SkillNormalizer.normalizeSkill("NodeJS"));
        assertEquals(canonical, SkillNormalizer.normalizeSkill("node js"));
        assertEquals("node.js", canonical, "Node.js 归一化结果为 \"node.js\"");
    }

    @Test
    @DisplayName("4 普通技能不受影响:Java/MySQL/Redis 只做小写与去分隔符")
    void normalSkillsUnaffected() {
        assertEquals("java", SkillNormalizer.normalizeSkill("Java"));
        assertEquals("java", SkillNormalizer.normalizeSkill("JAVA"));
        assertEquals("mysql", SkillNormalizer.normalizeSkill("MySQL"));
        assertEquals("redis", SkillNormalizer.normalizeSkill("Redis"));
        assertEquals("小程序开发", SkillNormalizer.normalizeSkill("小程序开发"),
                "中文名称原样保留");
    }

    @Test
    @DisplayName("5 null/空白输入 → 空串(调用方按空集过滤)")
    void nullAndBlankReturnEmpty() {
        assertEquals("", SkillNormalizer.normalizeSkill(null));
        assertEquals("", SkillNormalizer.normalizeSkill(""));
        assertEquals("", SkillNormalizer.normalizeSkill("   "));
    }

    @Test
    @DisplayName("6 大小写/分隔符不敏感:同一技能的多种写法归一为同一结果")
    void caseAndSeparatorInsensitive() {
        String[] variants = {"MySQL", "mysql", "My SQL", "my_sql", "MY-SQL", "my.sql"};
        String first = SkillNormalizer.normalizeSkill(variants[0]);
        for (String variant : variants) {
            assertEquals(first, SkillNormalizer.normalizeSkill(variant),
                    "写法差异不应影响归一化结果: " + variant);
        }
        assertEquals("mysql", first);
    }

    @Test
    @DisplayName("7 归一化幂等:已归一化的名称再归一次不变(含别名键)")
    void idempotentForNormalizedNames() {
        assertEquals(SkillNormalizer.normalizeSkill("spring boot"),
                SkillNormalizer.normalizeSkill(
                        SkillNormalizer.normalizeSkill("Spring Boot")),
                "别名输出 \"spring boot\" 再归一次应稳定");
        assertEquals(SkillNormalizer.normalizeSkill("node.js"),
                SkillNormalizer.normalizeSkill(
                        SkillNormalizer.normalizeSkill("Node.js")),
                "别名输出 \"node.js\" 再归一次应稳定");
        assertEquals(SkillNormalizer.normalizeSkill("vue"),
                SkillNormalizer.normalizeSkill(
                        SkillNormalizer.normalizeSkill("Vue")),
                "普通结果再归一次应稳定");
    }
}