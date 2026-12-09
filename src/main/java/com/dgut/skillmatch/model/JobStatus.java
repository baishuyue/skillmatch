package com.dgut.skillmatch.model;

import java.util.Locale;

/**
 * 岗位状态机(8.2):DRAFT → PUBLISHED → ARCHIVED,单向前行;
 * 只有 DRAFT 允许删除,只有 PUBLISHED 参与推荐。
 */
public enum JobStatus {
    DRAFT("草稿"), PUBLISHED("已发布"), ARCHIVED("已归档");

    private final String label;

    JobStatus(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    public static JobStatus fromDb(String value) {
        return value == null ? null : JobStatus.valueOf(value.toUpperCase(Locale.ROOT));
    }

    /** 状态机迁移是否合法。 */
    public boolean canTransitionTo(JobStatus next) {
        return (this == DRAFT && next == PUBLISHED)
                || (this == PUBLISHED && next == ARCHIVED);
    }
}