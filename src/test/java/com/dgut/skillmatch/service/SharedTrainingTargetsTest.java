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

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static com.dgut.skillmatch.model.EducationRequirement.ANY;
import static com.dgut.skillmatch.model.RequirementType.REQUIRED;
import static com.dgut.skillmatch.service.JobComparisonService.targets;
import static org.junit.jupiter.api.Assertions.*;

class SharedTrainingTargetsTest {
    private static final Profile STUDENT = new Profile(true, EducationLevel.BACHELOR, 2028, "广州");
    // 前两编号截断到 int 后相同；受益岗位必须保留选择顺序，而非按编号排序。
    private static final long A = 4_294_967_299L, B = 3L, C = 51L;
    private static final List<Long> IDS = List.of(A, B, C);

    private static ComparedJob job(long id, EducationRequirement degree, boolean verify, SkillCheck... skills) {
        var listing = new Listing(id, "开发", "单位", "广州", null, null,
                EmploymentType.BOTH, WorkMode.ONSITE, degree, null, null);
        return new ComparedJob(listing, List.of(skills), verify);
    }

    private static SkillCheck gap(long id, int self, int required) {
        return new SkillCheck(id, "SQL", REQUIRED, required, self, Status.BELOW);
    }

    // 每岗 11 种取值：0 未列，1..5 必需，-1..-5 优先。self=0 表示未评。
    private static List<ComparedJob> jobs(int self, int[] needs, int mask) {
        var jobs = new ArrayList<ComparedJob>();
        for (int i = 0; i < needs.length; i++) {
            long id = IDS.get(i);
            boolean verify = (mask & (1 << i)) == 0;
            int level = Math.abs(needs[i]);
            if (level == 0) {
                jobs.add(job(id, ANY, verify));
            } else {
                var type = needs[i] > 0 ? REQUIRED : RequirementType.PREFERRED;
                var status = self == 0 ? Status.UNKNOWN : self >= level ? Status.MET : Status.BELOW;
                jobs.add(job(id, ANY, verify, new SkillCheck(1, "SQL", type, level, self == 0 ? null : self, status)));
            }
        }
        return jobs;
    }

    // 独立基准：遍历全部可提升等级，不使用生产代码的候选门槛或交叉乘法。
    // 跨度仅 1..4，12 是公倍数。得分、覆盖数均相同时自然保留先遇到的小跨度。
    private static List<TrainingTarget> expected(int self, int[] needs, int mask) {
        if (self == 0) return List.of();
        int bestScore = 0, bestLevel = 0;
        List<Long> best = List.of();
        for (int level = self + 1; level <= 5; level++) {
            var covered = new ArrayList<Long>();
            for (int i = 0; i < needs.length; i++) {
                if ((mask & (1 << i)) != 0 && self < needs[i] && needs[i] <= level) covered.add(IDS.get(i));
            }
            if (covered.size() < 2) continue;
            int score = 12 * covered.size() / (level - self);
            if (score > bestScore || (score == bestScore && covered.size() > best.size())) {
                best = covered;
                bestLevel = level;
                bestScore = score;
            }
        }
        return best.isEmpty() ? List.of() : List.of(new TrainingTarget(1, "SQL", self, bestLevel, best));
    }

    @Test
    void everySingleSkillCombinationAndEligibilityMaskMatchesIndependentOracle() {
        int cases = 0, nonempty = 0, allEligible = 0, rawNonempty = 0;
        for (int n : List.of(2, 3)) {
            int full = (1 << n) - 1;
            int combinations = n == 2 ? 11 * 11 : 11 * 11 * 11;
            for (int self = 0; self <= 5; self++) {
                for (int code = 0; code < combinations; code++) {
                    int[] needs = new int[n];
                    for (int i = 0, digits = code; i < n; i++, digits /= 11) needs[i] = digits % 11 - 5;
                    for (int mask = 0; mask <= full; mask++) {
                        String fixture = self + " / " + Arrays.toString(needs) + " / " + mask;
                        var selected = jobs(self, needs, mask);
                        var want = expected(self, needs, mask);
                        var plan = JobPreparationPlan.build(STUDENT, selected);
                        var actual = plan.exercises().stream().map(JobPreparationPlan.Exercise::target).toList();
                        assertEquals(want, actual, fixture);
                        assertEquals(n, plan.selected(), fixture);
                        cases++;
                        if (!actual.isEmpty()) nonempty++;
                        if (mask == full) {
                            var raw = targets(selected);
                            assertEquals(want, raw, fixture);
                            allEligible++;
                            if (!raw.isEmpty()) rawNonempty++;
                        }
                    }
                }
            }
        }
        assertEquals(66_792, cases);
        assertEquals(1_810, nonempty);
        assertEquals(8_712, allEligible);
        assertEquals(820, rawNonempty);
    }

    @Test
    void allThresholdsCompeteAndEqualEfficiencyFavorsBroaderCoverage() {
        assertEquals(List.of(new TrainingTarget(1, "SQL", 1, 3, List.of(A, B))),
                targets(jobs(1, new int[]{2, 3, 5}, 7)));
        assertEquals(List.of(new TrainingTarget(1, "SQL", 1, 4, IDS)),
                targets(jobs(1, new int[]{3, 3, 4}, 7)));
    }

    @Test
    void removingOneConflictCanRaiseTheSharedGoalWithoutChangingEachJobsNeed() {
        var a = job(A, EducationRequirement.MASTER, false, gap(1, 2, 3));
        var b = job(B, ANY, false, gap(1, 2, 3));
        var c = job(C, ANY, false, gap(1, 2, 5));
        var selected = List.of(a, b, c);
        var comparison = new JobComparisonService.Comparison(STUDENT, selected, targets(selected));
        var plan = comparison.preparation();
        assertEquals(List.of(new TrainingTarget(1, "SQL", 2, 3, List.of(A, B))), comparison.targets());
        assertEquals(List.of(new TrainingTarget(1, "SQL", 2, 5, List.of(B, C))),
                plan.exercises().stream().map(JobPreparationPlan.Exercise::target).toList());
        assertEquals(3, b.skills().getFirst().requiredLevel());
        assertEquals(3, plan.selected());
        assertFalse(plan.notices().getFirst().conflicts().isEmpty());
        var pending = job(C, ANY, true, gap(1, 2, 5));
        assertTrue(JobPreparationPlan.build(STUDENT, List.of(a, b, pending)).exercises().isEmpty());
    }

    @Test
    void duplicatesKeepFirstPositionButLastQualifyingValueAndNeverAddCoverage() {
        var stale = new SkillCheck(8, "旧名", REQUIRED, 5, null, Status.BELOW);
        var first = job(A, ANY, false, stale);
        var second = job(B, ANY, false, new SkillCheck(8, "别名", REQUIRED, 4, null, Status.BELOW));
        var ignored = new SkillCheck(8, "忽略", RequirementType.PREFERRED, 5, 1, Status.BELOW);
        var last = job(A, ANY, false, gap(8, 2, 3), ignored);
        assertTrue(targets(List.of(first, last)).isEmpty());
        assertTrue(targets(List.of(last)).isEmpty());
        var result = targets(List.of(first, second, last));
        assertEquals(List.of(new TrainingTarget(8, "SQL", 2, 4, List.of(A, B))), result);
        assertThrows(UnsupportedOperationException.class, result::clear);
        assertThrows(UnsupportedOperationException.class, () -> result.getFirst().jobIds().clear());
    }

    @Test
    void equalNamesDoNotMergeDistinctSkillsAndOnlyTheBestThreeSurvive() {
        var skills = new SkillCheck[]{gap(65, 1, 3), gap(33, 1, 3), gap(17, 1, 3), gap(1, 1, 3)};
        var top = targets(List.of(job(B, ANY, false, skills), job(A, ANY, false, skills)));
        assertEquals(List.of(new TrainingTarget(1, "SQL", 1, 3, List.of(B, A)),
                new TrainingTarget(17, "SQL", 1, 3, List.of(B, A)),
                new TrainingTarget(33, "SQL", 1, 3, List.of(B, A))), top);
    }

    @Test
    void globalRankingUsesEfficiencyThenCoverageBeforeId() {
        var skills = new SkillCheck[]{gap(1, 1, 3), gap(2, 1, 4), gap(3, 1, 2)};
        var top = targets(List.of(job(A, ANY, false, skills), job(B, ANY, false, skills),
                job(C, ANY, false, gap(2, 1, 4))));
        assertEquals(List.of(new TrainingTarget(3, "SQL", 1, 2, List.of(A, B)),
                new TrainingTarget(2, "SQL", 1, 4, IDS),
                new TrainingTarget(1, "SQL", 1, 3, List.of(A, B))), top);
    }
}
