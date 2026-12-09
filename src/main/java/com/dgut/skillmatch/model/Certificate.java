package com.dgut.skillmatch.model;

import java.time.LocalDate;

/** 学生证书。数量参与潜力分(0/1/2+ 满分)。 */
public record Certificate(long id, long studentId, String name, String issuer,
                          LocalDate obtainedDate, String score) {
}