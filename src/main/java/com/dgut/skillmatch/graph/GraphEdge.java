package com.dgut.skillmatch.graph;

/**
 * 技能图的一条边(内存口径)。PREREQUISITE 有向;RELATED / CO_OCCURS 无向,
 * 无向对在库中只存一行,SkillGraph 构建时双向展开(成对入邻接表)。
 */
public record GraphEdge(long fromSkillId, long toSkillId, RelationType type, double weight) {

    /** 反向视图(无向边双向展开用)。 */
    GraphEdge reversed() {
        return new GraphEdge(toSkillId, fromSkillId, type, weight);
    }
}