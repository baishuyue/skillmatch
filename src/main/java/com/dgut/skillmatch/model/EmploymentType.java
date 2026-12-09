package com.dgut.skillmatch.model;

import java.util.Locale;

/** 用工类型:实习 / 全职 / 两者皆可(学生偏好与岗位要求共用取值)。 */
public enum EmploymentType {
    INTERNSHIP("实习"), FULL_TIME("全职"), BOTH("两者皆可");

    private final String label;

    EmploymentType(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    public static EmploymentType fromDb(String value) {
        return value == null ? null : EmploymentType.valueOf(value.toUpperCase(Locale.ROOT));
    }
}