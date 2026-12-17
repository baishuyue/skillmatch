package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.repository.JobComparisonDao.Profile;
import com.dgut.skillmatch.service.IndividualPreparation;
import com.dgut.skillmatch.service.JobComparisonService.*;
import org.junit.jupiter.api.Test;

import java.util.List;

import static com.dgut.skillmatch.model.EducationRequirement.*;
import static com.dgut.skillmatch.model.RequirementType.*;
import static com.dgut.skillmatch.service.IndividualPreparation.Kind.*;
import static com.dgut.skillmatch.ui.JobThresholdDetailsTest.*;
import static org.junit.jupiter.api.Assertions.*;

class IndividualPreparationTest {
    private static SkillCheck unknown(long id, String name) {
        return new SkillCheck(id, name, REQUIRED, 4, null, Status.UNKNOWN);
    }

    @Test void distinctGoalsKeepOrderWithSameTitleAndNeverTreatUnknownAsMissingAbility() {
        var jobs = comparison(job(B, ANY, unknown(5, "SQL")), job(A, ANY, need(2, "Redis", 3)));
        var steps = IndividualPreparation.fallback(jobs);
        assertEquals(List.of(B, A), steps.stream().map(IndividualPreparation.Step::jobId).toList());
        var sql = steps.getFirst(); var redis = steps.getLast();
        assertEquals(SELF_CHECK, sql.kind());
        assertTrue(sql.action().contains("未评不代表不会")); assertTrue(sql.proof().isEmpty());
        assertEquals(PRACTICE, redis.kind()); assertTrue(redis.reason().contains("独立完成"));
        assertTrue(redis.action().contains("岗位查询加缓存")); assertTrue(redis.proof().contains("下架"));
    }

    @Test void eligibilityPrecedesKnownGapAndPreferredIsNeverPromoted() {
        var preferred = new SkillCheck(1, "SQL", PREFERRED, 5, 1, Status.BELOW);
        var jobs = comparison(job(A, MASTER, need(2, "Redis", 3)), job(B, ANY, preferred));
        var steps = IndividualPreparation.fallback(jobs);
        assertEquals(QUALIFICATION, steps.getFirst().kind()); assertFalse(steps.getFirst().action().contains("缓存"));
        assertEquals(CHECK_LISTING, steps.getLast().kind());
    }

    @Test void tiesUseStableSkillIdAndPreferAnActionableKnownGapWithoutChargingUnassessed() {
        var one = need(2, "Redis", 3); var two = need(7, "Java", 3); var distant = need(1, "SQL", 5);
        var unknown = unknown(3, "Git");
        for (var entries : List.of(new SkillCheck[]{two, distant, unknown, one}, new SkillCheck[]{one, unknown, two, distant})) {
            var job = comparison(job(A, ANY, entries), job(B, ANY));
            var step = IndividualPreparation.fallback(job).getFirst();
            assertEquals(PRACTICE, step.kind()); assertTrue(step.reason().startsWith("Redis"));
        }
    }

    @Test void allMetIsAnInvitationForEvidenceNotCertification() {
        var jobs = comparison(job(A, ANY, new SkillCheck(9,"Git", REQUIRED, 3, 4, Status.MET)), job(B, ANY));
        var step = IndividualPreparation.fallback(jobs).getFirst();
        assertEquals(PREPARE_PROOF,step.kind()); assertTrue(step.action().contains("实际作品")); assertTrue(step.action().contains("不是能力认证"));
    }

    @Test void invalidRequirementIsNotAClaimAndAbsentProfileDoesNotProducePersonalAdvice() {
        var malformed = new SkillCheck(1,"Git",REQUIRED,0,3,Status.MET);
        var jobs = comparison(job(A, ANY, malformed), job(B, ANY));
        assertEquals(CHECK_LISTING,IndividualPreparation.fallback(jobs).getFirst().kind());
        assertTrue(IndividualPreparation.fallback(new Comparison(new Profile(false,null,null,null),jobs.jobs(),List.of())).isEmpty());
    }

    @Test void existingCommonPracticeHasPriorityAndIsNotRepeated() {
        var jobs = comparison(job(A, ANY, need(2,"Redis",3)), job(B,ANY,need(2,"Redis",3)));
        assertEquals(1,jobs.preparation().exercises().size()); assertTrue(IndividualPreparation.fallback(jobs).isEmpty());
    }
}
