package com.dgut.skillmatch.model;

import java.math.BigDecimal;

/**
 * 岗位技能要求(含技能名,匹配引擎与展示共用)。
 * weight 1.0-3.0 决定该技能在 coverage 里的权重。
 */
public record JobSkill(long jobId, long skillId, String skillName, RequirementType importance,
                        int minLevel, BigDecimal weight) {
}