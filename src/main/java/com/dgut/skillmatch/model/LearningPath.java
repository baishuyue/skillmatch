package com.dgut.skillmatch.model;

import java.time.LocalDateTime;

/** 学习路径(每学生同一时间最多一条进行中: BIZ-005)。 */
public record LearningPath(long id, long studentId, long targetJobId, String title,
                           PathStatus status, LocalDateTime createdAt) {
}