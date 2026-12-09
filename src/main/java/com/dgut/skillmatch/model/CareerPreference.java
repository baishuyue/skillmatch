package com.dgut.skillmatch.model;

/**
 * 求职偏好(意向分的输入)。5 个字段的填写情况同时决定偏好完整度
 * (置信度公式中 preferenceCompleteness)。
 */
public record CareerPreference(long studentId, Long preferredCategoryId, String preferredCity,
                               Integer salaryMin, Integer salaryMax, EmploymentType employmentType,
                               RemotePreference remotePreference, String notes) {
}