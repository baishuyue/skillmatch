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

    /** 展示历史快照时只承认已记录的枚举值，不根据权重或今天的岗位反推。 */
    public static String recordedLabel(Object code) {
        for (RequirementType type : values()) {
            if (type.name().equals(code)) return type.label();
        }
        return "未区分";
    }

    public static RequirementType fromDb(String value) {
        return value == null ? null : RequirementType.valueOf(value.toUpperCase(Locale.ROOT));
    }
}