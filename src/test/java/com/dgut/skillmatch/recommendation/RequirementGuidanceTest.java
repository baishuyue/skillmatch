package com.dgut.skillmatch.recommendation;

import com.dgut.skillmatch.model.MatchDetail;
import com.dgut.skillmatch.model.MatchInsights;
import com.dgut.skillmatch.recommendation.RequirementAudit;
import com.dgut.skillmatch.recommendation.RequirementAudit.Check;
import com.dgut.skillmatch.recommendation.RequirementAudit.Skill;
import com.dgut.skillmatch.recommendation.RequirementAudit.Status;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class RequirementGuidanceTest {
    private static RequirementAudit audit(Integer level) {
        var condition = new Check("不限", Status.UNLISTED);
        return new RequirementAudit("Q1", 88, condition, condition, condition,
                List.of(new Skill(11, "Java", 4, level, BigDecimal.ONE)));
    }

    private static MatchDetail detail(double delta) {
        var trial = new MatchInsights.CounterfactualItem("Java", 2, 3, delta, 71);
        var insights = new MatchInsights("3.0", "3.0", null, null, null,
                List.of(trial), null, null, List.of(), List.of());
        return new MatchDetail(88, "", "", null, null, BigDecimal.valueOf(65),
                null, null, "[]", "[]", "{}", insights);
    }

    @Test void noLevelDoesNotMeanFailureOrPredictedSkillGain() {
        assertTrue(RequirementGuidance.advice(audit(null)).contains("先核对"));
        assertFalse(RequirementGuidance.advice(audit(null)).contains("先练"));
        assertEquals("", RequirementGuidance.scenario(detail(6), audit(null)));
        assertTrue(RequirementGuidance.advice(audit(4)).contains("作品证据"));
    }

    @Test void exercisesUseOnlyExactSkillAndFallBackWhenUnknown() {
        assertTrue(RequirementGuidance.exercise("JavaScript").contains("乱序返回"));
        assertTrue(RequirementGuidance.exercise("Java").contains("分页查询"));
        assertFalse(RequirementGuidance.exercise("JavaScript").contains("分页查询"));
        assertTrue(RequirementGuidance.exercise("Redis").contains("缓存"));
        assertTrue(RequirementGuidance.exercise("Java Spring").contains("对应岗位职责"));
    }

    @Test void singleSkillExampleRequiresConsistentScoreAndLevel() {
        assertTrue(RequirementGuidance.advice(audit(2)).contains("自评 2 级，岗位需 4 级"));
        assertTrue(RequirementGuidance.scenario(detail(6), audit(2)).contains("65 变为 71"));
        assertEquals("", RequirementGuidance.scenario(detail(5), audit(2)));
        assertEquals("", RequirementGuidance.scenario(detail(6), audit(1)));
    }
}
