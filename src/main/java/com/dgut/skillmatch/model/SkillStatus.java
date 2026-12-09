package com.dgut.skillmatch.model;

import java.util.Locale;

/** 技能字典状态:启用 / 停用(停用技能不再出现在可选项)。 */
public enum SkillStatus {
    ACTIVE, DISABLED;

    public static SkillStatus fromDb(String value) {
        return value == null ? null : SkillStatus.valueOf(value.toUpperCase(Locale.ROOT));
    }
}