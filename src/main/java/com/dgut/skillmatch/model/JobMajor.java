package com.dgut.skillmatch.model;

/**
 * 岗位专业要求(含专业名与类别,供专业匹配判断与展示)。
 */
public record JobMajor(long jobId, long majorId, String majorName, String majorCategory,
                       RequirementType requirementType) {
}