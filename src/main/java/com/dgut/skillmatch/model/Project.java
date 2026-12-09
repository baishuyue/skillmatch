package com.dgut.skillmatch.model;

import java.time.LocalDate;

/**
 * 学生项目经历。techStack / role / description 三个字段共同决定
 * 项目质量分(附录 A.5:全部非空为完整项目)。
 */
public record Project(long id, long studentId, String name, String role, String techStack,
                      String description, LocalDate startDate, LocalDate endDate, String url) {
}