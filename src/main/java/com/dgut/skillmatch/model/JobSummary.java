package com.dgut.skillmatch.model;

import java.time.LocalDateTime;

/**
 * 岗位列表条目(含类别名,供列表页/推荐结果页展示)。
 */
public record JobSummary(long id, String title, String categoryName, String companyName,
                         String city, Integer salaryMin, Integer salaryMax,
                         EmploymentType employmentType, WorkMode workMode,
                         JobStatus status, LocalDateTime publishedAt) {
    public String salaryText() {
        if (salaryMin == null || salaryMax == null) {
            return "面议";
        }
        return salaryMin + "-" + salaryMax + " 元/月";
    }
}