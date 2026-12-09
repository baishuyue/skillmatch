package com.dgut.skillmatch.model;

import java.time.LocalDateTime;

/** 收藏/求职意向(学生本人写,管理员只读查看)。 */
public record JobInterest(long id, long studentId, long jobId, InterestType type,
                          InterestStatus status, String note, LocalDateTime createdAt) {
}