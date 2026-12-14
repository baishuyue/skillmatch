package com.dgut.skillmatch.service;

import com.dgut.skillmatch.model.EducationLevel;
import com.dgut.skillmatch.model.EducationRequirement;
import com.dgut.skillmatch.model.EmploymentType;
import com.dgut.skillmatch.model.RequirementType;
import com.dgut.skillmatch.model.WorkMode;
import com.dgut.skillmatch.repository.JobComparisonDao.Listing;
import com.dgut.skillmatch.repository.JobComparisonDao.Profile;
import com.dgut.skillmatch.service.JobComparisonService.ComparedJob;
import com.dgut.skillmatch.service.JobComparisonService.SkillCheck;
import com.dgut.skillmatch.service.JobComparisonService.Status;
import com.dgut.skillmatch.service.JobComparisonService.TrainingTarget;
import org.junit.jupiter.api.Test;

import java.util.List;

import static com.dgut.skillmatch.model.EducationRequirement.ANY;
import static com.dgut.skillmatch.model.EducationRequirement.BACHELOR;
import static org.junit.jupiter.api.Assertions.*;

class JobPreparationPlanTest {
    private static final Profile STUDENT = new Profile(true, EducationLevel.BACHELOR, 2028, "北京");
    private static final SkillCheck REDIS = required(1, "Redis", 3, 2);
    private static final SkillCheck UNKNOWN = required(2, "Java", 4, null);

    private static SkillCheck required(long id, String name, int need, Integer self) {
        return new SkillCheck(id, name, RequirementType.REQUIRED, need, self,
                self == null ? Status.UNKNOWN : self < need ? Status.BELOW : Status.MET);
    }

    private static ComparedJob job(long id, EducationRequirement degree, Integer first, Integer last,
                                    boolean verifyMajor, SkillCheck... skills) {
        var listing = new Listing(id, "相同岗位", "示例单位", "广州", null, null,
                EmploymentType.BOTH, WorkMode.ONSITE, degree, first, last);
        return new ComparedJob(listing, List.of(skills), verifyMajor);
    }

    @Test
    void onlyNewlyCoveredRequirementsCountAndMissingSkillsStayUnknown() {
        var a = job(7, BACHELOR, 2028, 2028, false, REDIS, UNKNOWN);
        var b = job(3, ANY, 2028, null, false, REDIS, required(3, "SQL", 3, 2));
        var c = job(9, BACHELOR, null, 2028, false, required(1, "Redis", 5, 2), UNKNOWN);
        var plan = JobPreparationPlan.build(STUDENT, List.of(b, c, a));

        assertEquals(3, plan.selected());
        assertTrue(plan.notices().isEmpty());
        assertEquals(List.of("Java"), plan.missingSkills());
        assertEquals(1, plan.exercises().size());
        var exercise = plan.exercises().getFirst();
        assertEquals(new TrainingTarget(1, "Redis", 2, 3, List.of(3L, 7L)), exercise.target());
        assertEquals(List.of(new JobPreparationPlan.Impact(3L, 1, 0),
                new JobPreparationPlan.Impact(7L, 0, 1)), exercise.impacts());
        assertTrue(exercise.task().work().contains("缓存"));
        assertTrue(exercise.task().proof().contains("下架"));
    }

    @Test
    void removeConflictingRoleBeforeSelectingBestThreeNotAfterwards() {
        var second = required(2, "Java", 3, 2);
        var third = required(3, "SQL", 3, 2);
        var fourth = required(4, "Python", 5, 2);
        var a = job(1, BACHELOR, null, null, false, REDIS, second, third, fourth);
        var b = job(2, ANY, null, null, false, fourth);
        var c = job(3, EducationRequirement.MASTER, null, 2027, true, REDIS, second, third);
        var jobs = List.of(a, b, c);
        var legacy = JobComparisonService.targets(jobs);
        assertEquals(List.of(1L, 2L, 3L), legacy.stream().map(TrainingTarget::skillId).toList());
        var comparison = new JobComparisonService.Comparison(STUDENT, jobs, legacy);
        var plan = comparison.preparation();

        assertEquals(legacy, comparison.targets());
        assertEquals(3, plan.selected());
        assertEquals(1, plan.notices().size());
        var notice = plan.notices().getFirst();
        assertEquals(3, notice.jobId());
        assertEquals(2, notice.conflicts().size());
        assertEquals(1, notice.verify().size());
        assertEquals(1, plan.exercises().size());
        assertEquals(4, plan.exercises().getFirst().target().skillId());
        assertEquals(List.of(1L, 2L), plan.exercises().getFirst().target().jobIds());
    }

    @Test
    void verifyOnlyIsNotAConflictAndNeverInflatesCoverage() {
        var a = job(1, ANY, null, null, false, REDIS);
        var b = job(2, BACHELOR, 2027, 2029, true, REDIS);
        var c = job(3, ANY, 2029, 2027, false, REDIS);
        var plan = JobPreparationPlan.build(new Profile(true, null, null, null), List.of(a, b, c));
        assertTrue(plan.exercises().isEmpty());
        assertTrue(plan.notices().stream().allMatch(n -> n.conflicts().isEmpty()));
        assertEquals(3, plan.notices().getFirst().verify().size());
        assertEquals(1, plan.notices().getLast().verify().size());
        var early = job(4, ANY, 2029, null, false, REDIS);
        assertFalse(JobPreparationPlan.build(STUDENT, List.of(a, early))
                .notices().getFirst().conflicts().isEmpty());
    }

    @Test
    void disjointOrPreferredOrUnknownIsNotACommonExercise() {
        var preferred = new SkillCheck(1, "Redis", RequirementType.PREFERRED, 3, 2, Status.BELOW);
        var a = job(1, ANY, null, null, false, REDIS, UNKNOWN);
        var b = job(2, ANY, null, null, false, preferred, UNKNOWN);
        var c = job(3, ANY, null, null, false, required(3, "SQL", 3, 1));
        var plan = JobPreparationPlan.build(STUDENT, List.of(a, b, c));
        assertTrue(plan.exercises().isEmpty());
        assertEquals(List.of("Java"), plan.missingSkills());
        assertTrue(JobPreparationPlan.build(STUDENT, List.of(c, job(4, ANY, null, null, false)))
                .missingSkills().isEmpty());
    }
}
