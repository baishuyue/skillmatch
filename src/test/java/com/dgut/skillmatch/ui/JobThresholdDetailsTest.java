package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.model.EducationLevel;
import com.dgut.skillmatch.model.EducationRequirement;
import com.dgut.skillmatch.model.EmploymentType;
import com.dgut.skillmatch.model.RequirementType;
import com.dgut.skillmatch.model.WorkMode;
import com.dgut.skillmatch.recommendation.SkillTaskGuide;
import com.dgut.skillmatch.repository.JobComparisonDao.Listing;
import com.dgut.skillmatch.repository.JobComparisonDao.Profile;
import com.dgut.skillmatch.service.JobComparisonService.*;
import com.dgut.skillmatch.service.JobPreparationPlan;
import com.dgut.skillmatch.service.JobPreparationPlan.Exercise;
import com.dgut.skillmatch.service.JobPreparationPlan.Impact;
import com.dgut.skillmatch.service.JobPreparationPlan.Notice;
import org.junit.jupiter.api.Test;

import java.util.List;

import static com.dgut.skillmatch.model.EducationRequirement.ANY;
import static com.dgut.skillmatch.model.EducationRequirement.MASTER;
import static com.dgut.skillmatch.model.RequirementType.PREFERRED;
import static com.dgut.skillmatch.model.RequirementType.REQUIRED;
import static org.junit.jupiter.api.Assertions.*;

class JobThresholdDetailsTest {
    static final long A = 7L, B = 4_294_967_299L, C = 3L;

    static ComparedJob job(long id, EducationRequirement degree, SkillCheck... skills) {
        var listing = new Listing(id, "同名研发岗", "单位" + (id == A ? "甲" : id == B ? "乙" : "丙"), "广州",
                null, null, EmploymentType.BOTH, WorkMode.ONSITE, degree, null, null);
        return new ComparedJob(listing, List.of(skills), false);
    }

    static SkillCheck need(long skill, String name, int minimum) {
        return new SkillCheck(skill, name, REQUIRED, minimum, 2, Status.BELOW);
    }

    static Comparison comparison(ComparedJob... jobs) {
        return new Comparison(new Profile(true, EducationLevel.BACHELOR, 2028, "广州"), List.of(jobs), List.of());
    }

    private static List<Integer> minimums(JobThresholdDetails detail) {
        return detail.thresholds().stream().map(JobThresholdDetails.Threshold::minimum).toList();
    }

    @Test
    void keepsTheTwoActualThresholdsAndTheAllSelectedDenominatorWhenAIsExcluded() {
        var snapshot = comparison(job(A, MASTER, need(1, "SQL", 3)),
                job(B, ANY, need(1, "SQL", 3)), job(C, ANY, need(1, "SQL", 5)));
        var plan = snapshot.preparation();
        var exercise = plan.exercises().getFirst();
        var detail = JobThresholdDetails.from(snapshot, plan, exercise).orElseThrow();
        assertEquals(3, plan.selected());
        assertEquals(A, plan.notices().getFirst().jobId());
        assertEquals(2, detail.selfLevel());
        assertEquals(5, detail.targetLevel());
        assertEquals(List.of(
                new JobThresholdDetails.Threshold(1, "同名研发岗", "单位乙", 3),
                new JobThresholdDetails.Threshold(2, "同名研发岗", "单位丙", 5)), detail.thresholds());
        assertThrows(UnsupportedOperationException.class, detail.thresholds()::clear);
    }

    @Test
    void matchedByIdsNotNamesAndDoesNotIncludeUncoveredJobs() {
        var snapshot = comparison(job(C, ANY, need(1, "SQL", 5), need(99, "SQL", 4)),
                job(B, ANY, need(99, "SQL", 4), need(1, "SQL", 3)),
                job(A, ANY, need(1, "SQL", 3), need(99, "SQL", 4)));
        var plan = snapshot.preparation();
        assertEquals(2, plan.exercises().size());
        var first = JobThresholdDetails.from(snapshot, plan, plan.exercises().getFirst()).orElseThrow();
        var second = JobThresholdDetails.from(snapshot, plan, plan.exercises().getLast()).orElseThrow();
        assertEquals(3, first.targetLevel());
        assertEquals(List.of("单位乙", "单位甲"), first.thresholds().stream().map(JobThresholdDetails.Threshold::company).toList());
        assertEquals(List.of(3, 3), minimums(first));
        assertEquals(4, second.targetLevel());
        assertEquals(List.of(4, 4, 4), minimums(second));
        assertEquals(List.of("单位丙", "单位乙", "单位甲"),
                second.thresholds().stream().map(JobThresholdDetails.Threshold::company).toList());
    }

    private static Exercise proposed(int self, int target, List<Long> ids, List<Long> impacts) {
        return new Exercise(new TrainingTarget(1, "SQL", self, target, ids), SkillTaskGuide.of("SQL", target),
                impacts.stream().map(id -> new Impact(id, 0, 0)).toList());
    }

    private static JobPreparationPlan plan(Exercise exercise, Notice... notices) {
        return new JobPreparationPlan(2, List.of(notices), List.of(exercise), List.of());
    }

    @Test
    void evenOneBadSkillRowHidesAllThresholdNumbers() {
        var good = need(1, "SQL", 3);
        var invalid = List.of(
                List.<SkillCheck>of(),
                List.of(need(5, "SQL", 5)),
                List.of(need(1, "SQL", 5), need(1, "SQL", 5)),
                List.of(need(1, "SQL", 5), new SkillCheck(1, "SQL", PREFERRED, 5, 2, Status.BELOW)),
                List.of(new SkillCheck(1, "SQL", PREFERRED, 5, 2, Status.BELOW)),
                List.of(new SkillCheck(1, "SQL", REQUIRED, 5, null, Status.UNKNOWN)),
                List.of(new SkillCheck(1, "SQL", REQUIRED, 5, 2, Status.MET)),
                List.of(new SkillCheck(1, "SQL", REQUIRED, 5, null, Status.BELOW)),
                List.of(new SkillCheck(1, "SQL", REQUIRED, 5, 1, Status.BELOW)),
                List.of(need(1, "别名", 5)),
                List.of(need(1, "SQL", 2)),
                List.of(need(1, "SQL", 4)),
                List.of(need(1, "SQL", 6)));
        var exercise = proposed(2, 5, List.of(B, C), List.of(B, C));
        for (var checks : invalid) {
            var snapshot = comparison(job(B, ANY, good), job(C, ANY, checks.toArray(SkillCheck[]::new)));
            assertTrue(JobThresholdDetails.from(snapshot, plan(exercise), exercise).isEmpty(), checks::toString);
        }
    }

    @Test
    void rejectsInconsistentImpactReferencesSelectionOrderingAndNotices() {
        var snapshot = comparison(job(B, ANY, need(1, "SQL", 3)), job(C, ANY, need(1, "SQL", 5)));
        var ids = List.of(B, C);
        var invalid = List.of(
                proposed(2, 5, List.of(B), ids),
                proposed(2, 5, ids, List.of(B)),
                proposed(2, 5, List.of(B, B), List.of(B, B)),
                proposed(2, 5, List.of(B, A), List.of(B, A)),
                proposed(2, 5, ids.reversed(), ids.reversed()),
                proposed(2, 5, ids, ids.reversed()),
                proposed(0, 5, ids, ids),
                proposed(2, 6, ids, ids),
                proposed(3, 3, ids, ids));
        for (var exercise : invalid) {
            assertTrue(JobThresholdDetails.from(snapshot, plan(exercise), exercise).isEmpty(), exercise::toString);
        }
        var exercise = proposed(2, 5, ids, ids);
        assertTrue(JobThresholdDetails.from(snapshot,
                plan(exercise, new Notice(C, List.of(), List.of("待核对"))), exercise).isEmpty());
        assertTrue(JobThresholdDetails.from(snapshot,
                plan(exercise, new Notice(B, List.of("不满足"), List.of())), exercise).isEmpty());

        var dup = comparison(job(B, ANY, need(1, "SQL", 3)), job(B, ANY, need(1, "SQL", 5)));
        assertTrue(JobThresholdDetails.from(dup, plan(exercise), exercise).isEmpty());
        assertTrue(JobThresholdDetails.from(snapshot, plan(exercise),
                proposed(2, 5, ids, ids)).isEmpty(), "不得使用另一份计划的练习");
    }
}
