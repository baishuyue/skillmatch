package com.dgut.skillmatch.model;

import java.time.LocalDateTime;

/**
 * 岗位(完整记录,管理/详情用)。列表页用 JobSummary 轻量记录。
 */
public record Job(long id, String title, long categoryId, String companyName, String city,
                   Integer salaryMin, Integer salaryMax, EducationRequirement educationRequirement,
                   Integer graduationYearMin, Integer graduationYearMax,
                   String description, String responsibilities,
                   EmploymentType employmentType, WorkMode workMode, JobStatus status,
                   String source, LocalDateTime publishedAt) {
    /** SEED 只表示内置演示来源，缺少该标记不等于来源真实。 */
    public static boolean isSeeded(String source) {
        return source != null && "SEED".equalsIgnoreCase(source.trim());
    }
}