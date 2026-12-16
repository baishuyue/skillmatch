package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.model.JobSkill;
import com.dgut.skillmatch.model.RequirementType;
import com.dgut.skillmatch.recommendation.EvidenceRanker.Check;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;

class SkillReflectionTest {
    private final JobSkill redis = new JobSkill(1, 5, "Redis", RequirementType.REQUIRED, 3, BigDecimal.ONE);

    @Test
    void unknownIsNotASelectedAnswerOrAGap() {
        for (var value : new String[]{SkillReflection.example("Redis", null), SkillReflection.example(null, 3)}) {
            assertTrue(value.contains("还没自评"));
            assertFalse(value.contains("缓存"));
        }
        String line = SkillReflection.comparison(new Check(redis, null, 1), false);
        assertTrue(line.contains("未填自评，待核对"));
        assertFalse(line.contains("建议继续练习"));
        assertTrue(line.contains("练习建议："));
        assertFalse(line.contains("自查示例") || line.contains("非招聘原文"));
        assertFalse(line.contains("已对上"));
    }

    @Test
    void compareTasksWithoutInventingProofOrTreatingTrialAsSaved() {
        String below = SkillReflection.comparison(new Check(redis, 2, 1), true);
        assertTrue(below.contains("临时自评：跟着做"));
        assertTrue(below.contains("目标：独立完成"));
        assertTrue(below.contains("缓存"));
        assertFalse(below.contains("级"));
        String detail = SkillReflection.numeric(new Check(redis, 2, 1.25), true);
        assertTrue(detail.contains("临时自评 2 级，差 1 级"));
        assertTrue(detail.contains("权重 1.25"));
        String met = SkillReflection.comparison(new Check(redis, 3, 1), false);
        assertTrue(met.contains("自评：独立完成，已对上"));
        assertFalse(met.contains("临时"));
    }

    @Test
    void taskAndProofAreExamplesNotPastClaims() {
        for (int level = 1; level <= 5; level++) {
            var example = SkillReflection.example("Redis", level);
            assertTrue(example.contains("技能自查"));
            assertFalse(example.contains("示例") || example.contains("非招聘原文"));
            assertTrue(example.contains("可用证据"));
            assertTrue(example.contains("缓存"));
        }
        assertFalse(SkillReflection.example("RedisPlus", 3).contains("缓存"));
    }
}
