package com.dgut.skillmatch.model;

import java.time.LocalDateTime;

/**
 * 岗位订阅(F-04):学生保存的岗位库筛选条件。
 * 空值一律表示「不限」;enabled=false 时参与列表但不参与首页提醒。
 */
public record JobAlert(long id, long userId, Long categoryId, String city,
                       Integer salaryMin, Integer salaryMax,
                       EmploymentType employmentType, RemotePreference remotePreference,
                       boolean enabled, LocalDateTime createdAt) {
}