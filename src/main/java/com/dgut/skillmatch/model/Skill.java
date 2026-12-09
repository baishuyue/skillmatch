package com.dgut.skillmatch.model;

/** 技能字典项。 */
public record Skill(long id, String name, Long categoryId, String description, SkillStatus status) {
}