package com.dgut.skillmatch.model;

import java.time.LocalDateTime;

/**
 * 岗位列表条目(含类别名,供列表页/推荐结果页展示)。
 */
public record JobSummary(long id, String title, String categoryName, String companyName,
                         String city, Integer salaryMin, Integer salaryMax,
                         EmploymentType employmentType, WorkMode workMode,
                         JobStatus status, LocalDateTime publishedAt, boolean seeded) {
    /** 原列表构造不携带来源，只能标为未核验。 */
    public JobSummary(long id, String title, String categoryName, String companyName,
                      String city, Integer salaryMin, Integer salaryMax,
                      EmploymentType employmentType, WorkMode workMode,
                      JobStatus status, LocalDateTime publishedAt) {
        this(id, title, categoryName, companyName, city, salaryMin, salaryMax,
                employmentType, workMode, status, publishedAt, false);
    }

    public String sourceLabel() {
        return seeded ? "演示样例" : "来源未核验";
    }

    public String salaryText() {
        if (salaryMin == null || salaryMax == null) {
            return "面议";
        }
        return salaryMin + "-" + salaryMax + " 元/月";
    }
}