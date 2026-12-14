package com.dgut.skillmatch.recommendation;

import com.dgut.skillmatch.recommendation.IntentShortlist.Signal;
import com.dgut.skillmatch.recommendation.IntentShortlist.Snapshot;
import com.dgut.skillmatch.recommendation.RequirementAudit.Check;
import com.dgut.skillmatch.recommendation.RequirementAudit.Skill;
import com.dgut.skillmatch.recommendation.RequirementAudit.Status;
import com.dgut.skillmatch.recommendation.ShortlistNext.Row;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;

import static com.dgut.skillmatch.recommendation.IntentShortlist.Band.OTHER;
import static com.dgut.skillmatch.recommendation.IntentShortlist.Band.REVIEW;
import static com.dgut.skillmatch.recommendation.IntentShortlist.Signal.*;
import static com.dgut.skillmatch.recommendation.RequirementAudit.Status.*;
import static com.dgut.skillmatch.recommendation.ShortlistNext.Kind.*;
import static com.dgut.skillmatch.recommendation.ShortlistNext.plan;
import static org.junit.jupiter.api.Assertions.*;

class ShortlistNextTest {
    private static final Skill JAVA = skill(3, "Java", null);
    private static final Skill SQL = skill(7, "SQL", null);
    private static final Skill REDIS = skill(8, "Redis", 2);
    private static final Skill MET_SKILL = skill(9, "Python", 4);

    private static Skill skill(long id, String name, Integer level) {
        return new Skill(id, name, 4, level, BigDecimal.ONE);
    }

    private static Row row(long job, Status education, Status year, Status major,
                           Signal category, Signal city, Skill... skills) {
        var audit = new RequirementAudit("Q1", job, new Check("本科", education),
                new Check("2027 年", year), new Check("软件工程", major), List.of(skills));
        return new Row(audit, new Snapshot("I1", job, category, city, MATCH, MATCH, MATCH));
    }

    private static Row same(long job, Skill... skills) {
        return row(job, MET, MET, MET, MATCH, MATCH, skills);
    }

    @Test void missingOrInconsistentSnapshotsDisableAdviceForWholeRun() {
        var first = same(1, JAVA);
        var other = same(2, JAVA);
        assertTrue(plan(null).isEmpty());
        assertTrue(plan(List.of()).isEmpty());
        for (Row bad : Arrays.asList(null, first, new Row(null, other.intent()), new Row(other.audit(), null),
                new Row(first.audit(), other.intent()), same(0, JAVA), same(2, skill(0, "Java", null)),
                same(2, skill(3, "Java", 1)), same(2, skill(3, "JavaScript", null)),
                row(2, MET, MET, MET, NOT_SET, MATCH, JAVA),
                row(2, MET, MET, MET, MATCH, NOT_SET, JAVA))) {
            assertTrue(plan(Arrays.asList(first, bad)).isEmpty(), String.valueOf(bad));
        }
    }

    @Test void anyExistingFocusSuppressesAdvice() {
        assertTrue(plan(List.of(same(2, JAVA), same(8, MET_SKILL))).isEmpty());
    }

    @Test void countsDistinctJobsWithinReviewOnlyAndRetainsAllOriginalRanks() {
        var roles = List.of(row(6, CONFLICT, MET, MET, MATCH, MATCH, JAVA),
                same(7, SQL, JAVA), row(1, MET, MET, MET, MATCH, DIFFERENT, JAVA),
                same(4, new Skill(7, "SQL", 2, null, BigDecimal.TWO)),
                same(2, REDIS), row(3, MET, MET, VERIFY, MATCH, MATCH, JAVA));
        var result = plan(roles).orElseThrow();
        assertEquals(REVIEW, result.band());
        assertEquals(ASSESS, result.kind());
        assertEquals(7, result.skillId());
        assertEquals(List.of(7L, 4L), result.jobIds());
        assertEquals(4, result.groupSize());
        assertTrue(result.message().contains("2 / 4") && result.message().contains("SQL"));
        assertFalse(result.message().contains("低于"));
        assertThrows(UnsupportedOperationException.class, () -> result.jobIds().add(2L));
        assertEquals(6, roles.size());
    }

    @Test void tieBreakUsesCheckPriorityThenOriginalRankThenStableSkillIdNotInputSkillOrder() {
        assertEquals(EDUCATION, plan(List.of(same(9, SQL),
                row(1, VERIFY, VERIFY, MET, MATCH, MATCH, SQL))).orElseThrow().kind());
        assertEquals(7, plan(List.of(same(9, SQL), same(1, JAVA))).orElseThrow().skillId());
        assertEquals(3, plan(List.of(same(1, SQL, JAVA))).orElseThrow().skillId());
        assertEquals(3, plan(List.of(same(1, JAVA, SQL))).orElseThrow().skillId());
    }

    @Test void pendingConditionsAndIncompleteTermsComeBeforeSkillAdviceForThatJob() {
        assertEquals(SET_CATEGORY, plan(List.of(row(3, MET, MET, MET, NOT_SET, MATCH, REDIS)))
                .orElseThrow().kind());
        assertEquals(CATEGORY, plan(List.of(row(3, MET, MET, MET, UNKNOWN, MATCH, REDIS)))
                .orElseThrow().kind());
        assertEquals(MAJOR, plan(List.of(row(3, MET, MET, VERIFY, MATCH, UNKNOWN, REDIS)))
                .orElseThrow().kind());
        assertEquals(CITY, plan(List.of(row(3, MET, MET, MET, MATCH, UNKNOWN, REDIS)))
                .orElseThrow().kind());
        assertEquals(REQUIREMENTS, plan(List.of(same(3))).orElseThrow().kind());
        assertEquals(ASSESS, plan(List.of(same(3, REDIS, JAVA))).orElseThrow().kind());
    }

    @Test void exampleTiedToActualNextSkillStepNotHardestJobOrAProfessionGuarantee() {
        var step = plan(List.of(same(1, REDIS),
                same(2, new Skill(8, "Redis", 5, 2, BigDecimal.ONE)))).orElseThrow();
        assertEquals(PRACTICE, step.kind());
        assertEquals(List.of(1L, 2L), step.jobIds());
        assertTrue(step.message().contains(SkillTaskGuide.of("Redis", 3).work()));
        assertTrue(step.message().contains(SkillTaskGuide.of("Redis", 3).proof()));
        assertFalse(step.message().contains("级"));
    }

    @Test void onlyDifferencesWhenTheyAreExplicitAndNeverTreatAsQualification() {
        var result = plan(List.of(row(1, CONFLICT, MET, MET, MATCH, DIFFERENT, REDIS),
                row(3, MET, MET, MET, MATCH, DIFFERENT, JAVA),
                row(2, MET, MET, MET, MATCH, DIFFERENT, JAVA))).orElseThrow();
        assertEquals(OTHER, result.band());
        assertEquals(CITY, result.kind());
        assertEquals(List.of(3L, 2L), result.jobIds());
        assertEquals(2, result.groupSize());
        assertTrue(result.message().contains("保留偏好"));
        assertFalse(result.message().contains("练习"));
    }

    @Test void sameDirectionDifferenceIsNotOutvotedByUnrelatedJobs() {
        var step = plan(List.of(row(2, MET, MET, MET, DIFFERENT, DIFFERENT, JAVA),
                row(3, MET, MET, MET, DIFFERENT, MATCH, JAVA),
                row(5, MET, MET, MET, MATCH, DIFFERENT, JAVA))).orElseThrow();
        assertEquals(CITY, step.kind());
        assertEquals(3, step.groupSize());
        assertEquals(List.of(5L), step.jobIds());
        assertTrue(step.message().contains("方向一致"));
    }

    @Test void incompleteTermsDoNotBecomeDifferencesOrReasonsToChangePreferences() {
        for (var signal : List.of(UNKNOWN, DIFFERENT)) {
            var audit = same(1, MET_SKILL).audit();
            var salary = new Snapshot("I1", 1, MATCH, MATCH, signal, MATCH, MATCH);
            var employment = new Snapshot("I1", 1, MATCH, MATCH, MATCH, signal, MATCH);
            var office = new Snapshot("I1", 1, MATCH, MATCH, MATCH, MATCH, signal);
            assertEquals(SALARY, plan(List.of(new Row(audit, salary))).orElseThrow().kind());
            assertEquals(EMPLOYMENT, plan(List.of(new Row(audit, employment))).orElseThrow().kind());
            var step = plan(List.of(new Row(audit, office))).orElseThrow();
            assertEquals(WORK_MODE, step.kind());
            assertEquals(signal == UNKNOWN ? REVIEW : OTHER, step.band());
            assertEquals(signal == UNKNOWN, step.message().contains("信息不足"));
        }
    }

    @Test void ifOnlyConflictsNoPretendSkillFixOrPreferenceChange() {
        var result = plan(List.of(row(1, CONFLICT, CONFLICT, MET, NOT_SET, DIFFERENT, JAVA),
                row(2, MET, CONFLICT, MET, NOT_SET, MATCH, REDIS))).orElseThrow();
        assertEquals(IntentShortlist.Band.CONFLICT, result.band());
        assertEquals(GRADUATION, result.kind());
        assertEquals(0, result.skillId());
        assertTrue(result.message().contains("毕业年份"));
        assertFalse(result.message().contains("偏好"));
    }
}
