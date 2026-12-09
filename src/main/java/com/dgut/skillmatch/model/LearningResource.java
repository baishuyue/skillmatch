package com.dgut.skillmatch.model;

/** 学习资源字典。 */
public record LearningResource(long id, long skillId, String title, ResourceType type,
                                String url, Difficulty difficulty, Integer estimatedHours) {
}