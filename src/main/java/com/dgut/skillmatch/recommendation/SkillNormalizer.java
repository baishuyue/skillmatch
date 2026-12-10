package com.dgut.skillmatch.recommendation;

/**
 * 技能名归一化(v2.0 算法设计 §4.1):小写、去空格/连字符/下划线(含句点),
 * 再套常见别名表(springboot→spring boot、vuejs→vue、nodejs→node.js)。
 *
 * <p>只用于「项目技术栈 ↔ 岗位技能」相关性判断(isRelatedProject 路径),
 * 不改变技能 ID 与技能分数;技能覆盖率计算仍按技能 ID 精确匹配。
 *
 * <p>句点一并去除是 §6.3 步骤 3 的增补:规格测试要求 "Vue" 与 "Vue.js"
 * 视为同一技能,仅去空格/连字符/下划线无法把 "vue.js" 归一到别名键 "vuejs",
 * 故把 '.' 也纳入去除字符("vue.js"→"vuejs"→"vue"、"node.js"→"nodejs"→"node.js")。
 */
public final class SkillNormalizer {
    private SkillNormalizer() {
    }

    /**
     * 归一化技能名:小写 → 去空格/连字符/下划线/句点 → 别名表映射。
     * null/空白输入返回空串(调用方按空集过滤)。
     */
    public static String normalizeSkill(String name) {
        String s = name == null ? "" : name.trim().toLowerCase();
        s = s.replace(" ", "").replace("-", "").replace("_", "").replace(".", "");
        return switch (s) {
            case "springboot" -> "spring boot";
            case "vuejs" -> "vue";
            case "nodejs" -> "node.js";
            default -> s;
        };
    }
}