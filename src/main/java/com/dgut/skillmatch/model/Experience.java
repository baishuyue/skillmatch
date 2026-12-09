package com.dgut.skillmatch.model;

import java.time.LocalDate;

/**
 * 学生实习/工作经历(position 为岗位名称,与岗位类别关键词共同决定相关性)。
 */
public record Experience(long id, long studentId, String company, String position,
                         LocalDate startDate, LocalDate endDate, String description) {
}