package com.dgut.skillmatch.model;

/** 专业字典(专业类别用于「同类别 4 分」的专业匹配判断)。 */
public record Major(long id, String name, String category) {
}