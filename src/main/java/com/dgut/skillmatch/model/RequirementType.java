package com.dgut.skillmatch.model;

import java.util.Locale;

/** 要求类型:岗位技能的重要程度 / 岗位专业的必需与加分。 */
public enum RequirementType {
    REQUIRED("必需"), PREFERRED("优先");

    private final String label;

    RequirementType(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    public static RequirementType fromDb(String value) {
        return value == null ? null : RequirementType.valueOf(value.toUpperCase(Locale.ROOT));
    }
}