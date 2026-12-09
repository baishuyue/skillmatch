package com.dgut.skillmatch.model;

/**
 * 技能掌握展示记录(技能编辑页/画像页用,含技能与分类名称)。
 */
public record SkillProficiency(long skillId, String skillName, String categoryName,
                                int level, String evidence) {
}