package com.dgut.skillmatch.graph;

/**
 * 技能关系类型(v3.0 图谱;对应 skill_relations.relation_type,
 * 设计见 docs/algorithm-design-v3.md §4.2)。
 *
 * <ul>
 *   <li>PREREQUISITE:先修,从 from 到 to 有向(掌握 from 更容易学 to);</li>
 *   <li>RELATED:相关,无向(学习迁移/技术栈相邻);</li>
 *   <li>CO_OCCURS:共现,无向(岗位技能列表中常一起出现)。</li>
 * </ul>
 */
public enum RelationType {
    PREREQUISITE,
    RELATED,
    CO_OCCURS;

    /** DB relation_type 字符串 → 枚举;未知值返回 null(加载器跳过,防御口径)。 */
    static RelationType fromDb(String value) {
        for (RelationType type : values()) {
            if (type.name().equals(value)) {
                return type;
            }
        }
        return null;
    }

    /** 无向语义:RELATED / CO_OCCURS 双向展开;PREREQUISITE 只有正向。 */
    boolean undirected() {
        return this == RELATED || this == CO_OCCURS;
    }
}