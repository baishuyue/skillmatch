package com.dgut.skillmatch.model;

import java.time.LocalDate;

/**
 * 学习路径步骤(含资源与技能名,展示用)。
 * priority 顺序即推荐学习顺序;done 勾选状态由学生本人更新。
 */
public record LearningPathItem(long id, long pathId, long skillId, String skillName,
                               Long resourceId, String resourceTitle, int priority,
                               Integer estimatedHours, boolean done, LocalDate dueDate) {
}