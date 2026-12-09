package com.dgut.skillmatch.model;

import java.util.Locale;

/** 学历层次:大专 < 本科 < 硕士 < 博士(按声明序比较)。 */
public enum EducationLevel {
    COLLEGE("大专"), BACHELOR("本科"), MASTER("硕士"), DOCTOR("博士");

    private final String label;

    EducationLevel(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    public static EducationLevel fromDb(String value) {
        return value == null ? null : EducationLevel.valueOf(value.toUpperCase(Locale.ROOT));
    }

    /** 当前学历是否满足岗位要求(低于要求返回 false)。 */
    public boolean meets(EducationRequirement requirement) {
        return requirement == EducationRequirement.ANY
                || ordinal() >= requirement.level().ordinal();
    }
}