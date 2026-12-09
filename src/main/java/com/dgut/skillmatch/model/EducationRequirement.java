package com.dgut.skillmatch.model;

import java.util.Locale;

/** 岗位学历要求:ANY 不限,或某一最低层次。 */
public enum EducationRequirement {
    COLLEGE("大专", EducationLevel.COLLEGE),
    BACHELOR("本科", EducationLevel.BACHELOR),
    MASTER("硕士", EducationLevel.MASTER),
    DOCTOR("博士", EducationLevel.DOCTOR),
    ANY("不限", null);

    private final String label;
    private final EducationLevel level;

    EducationRequirement(String label, EducationLevel level) {
        this.label = label;
        this.level = level;
    }

    public String label() {
        return label;
    }

    public EducationLevel level() {
        return level;
    }

    /** 学历不匹配时的得分:ANY 得 2.5,低于要求得 0(附录 A.4)。 */
    public double educationScore(EducationLevel actual) {
        if (this == ANY) {
            return 2.5;
        }
        return actual != null && actual.ordinal() >= level.ordinal() ? 5.0 : 0.0;
    }

    public static EducationRequirement fromDb(String value) {
        return value == null ? null : EducationRequirement.valueOf(value.toUpperCase(Locale.ROOT));
    }
}