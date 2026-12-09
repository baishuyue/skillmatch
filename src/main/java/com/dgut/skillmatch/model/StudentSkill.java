package com.dgut.skillmatch.model;

/**
 * 学生技能掌握(纯数据记录,不含名称 —— 展示时由 DAO 联查填充)。
 */
public record StudentSkill(long studentId, long skillId, int level, String evidence) {
}