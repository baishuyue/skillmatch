package com.dgut.skillmatch.recommendation;

import com.dgut.skillmatch.recommendation.RequirementAudit.Check;
import com.dgut.skillmatch.recommendation.RequirementAudit.Skill;
import com.dgut.skillmatch.recommendation.RequirementAudit.Status;

import java.math.BigDecimal;
import java.util.List;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SkillTaskGuideTest {
    private final Check none = new Check("不限", Status.UNLISTED);
    private final Skill gap = new Skill(1, "Redis", 3, 2, BigDecimal.ONE);
    private final Skill known = new Skill(2, "Java", 3, 4, BigDecimal.ONE);
    private final Skill unknown = new Skill(3, "SQL", 3, null, BigDecimal.ONE);

    private RequirementAudit audit(Skill... items) {
        return new RequirementAudit("Q1", 12, none, none, none, List.of(items));
    }

    @Test void noTaskWhenNoSkillAndUnknownNeverMeansFailure() {
        assertTrue(SkillTaskGuide.first(audit()).isEmpty());
        assertTrue(SkillTaskGuide.priority(audit()).contains("没有列出"));
        assertEquals(unknown, SkillTaskGuide.first(audit(known, gap, unknown)).orElseThrow());
        assertNull(unknown.level());
        assertEquals(gap, SkillTaskGuide.first(audit(known, gap)).orElseThrow());
        assertEquals(known, SkillTaskGuide.first(audit(known)).orElseThrow());
    }

    @Test void eligibilityConflictTakesPriorityOverExercise() {
        var blocked = new RequirementAudit("Q1", 12, new Check("本科", Status.CONFLICT), none, none, List.of(gap));
        assertTrue(SkillTaskGuide.priority(blocked).contains("先核实"));
        assertTrue(SkillTaskGuide.priority(audit(gap)).isEmpty());
    }

    @Test void goalsShowWorkAndEvidenceNotNumbers() {
        var redis = SkillTaskGuide.of("Redis", 3);
        assertTrue(redis.work().contains("独立"));
        assertTrue(redis.work().contains("缓存"));
        assertTrue(redis.proof().contains("下架"));
        assertEquals(5, java.util.stream.IntStream.rangeClosed(1, 5).mapToObj(SkillTaskGuide::action).distinct().count());
        for (int level = 1; level <= 5; level++) {
            var example = SkillTaskGuide.of("Redis", level);
            assertFalse(example.work().contains("级"));
            assertFalse(example.proof().isBlank());
        }
    }

    @Test void namesAreExactAndMissingMetadataCannotInventEmployerRequirements() {
        assertFalse(SkillTaskGuide.of("JavaScript", 3).work().contains("接口"));
        assertFalse(SkillTaskGuide.of("MyRedis", 3).work().contains("缓存"));
        assertTrue(SkillTaskGuide.of("内部工具", 3).proof().contains("核对岗位原文"));
        assertTrue(SkillTaskGuide.of("Redis", 7).proof().contains("不能据此判断"));
    }
}
