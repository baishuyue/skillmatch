package com.dgut.skillmatch.recommendation;

import com.dgut.skillmatch.model.JobSkill;
import com.dgut.skillmatch.recommendation.EvidenceRanker.Assessment;
import com.dgut.skillmatch.recommendation.EvidenceRanker.Opening;
import com.dgut.skillmatch.recommendation.EvidenceRanker.Range;
import com.dgut.skillmatch.recommendation.EvidenceRanker.State;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.dgut.skillmatch.model.RequirementType.PREFERRED;
import static com.dgut.skillmatch.model.RequirementType.REQUIRED;
import static com.dgut.skillmatch.recommendation.EvidenceRanker.rank;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EvidenceRankerTest {
    private static JobSkill required(long job, long skill, int min) {
        return new JobSkill(job, skill, "技能" + skill, REQUIRED, min, BigDecimal.ONE);
    }

    private static JobSkill preferred(long job, long skill, int min) {
        return new JobSkill(job, skill, "优先" + skill, PREFERRED, min, BigDecimal.ONE);
    }

    private static Opening opening(long id, JobSkill... skills) {
        return new Opening(id, "岗位" + id, "单位", List.of(skills));
    }

    private static List<Long> ids(List<Assessment> rows) {
        return rows.stream().map(a -> a.opening().jobId()).toList();
    }

    @Test
    void exactlyHalfKnownSeparatesUnknownFromBelowAndHonorsWeights() {
        var job = opening(1, new JobSkill(1, 1, "甲", REQUIRED, 4, BigDecimal.valueOf(2)),
                required(1, 2, 5), preferred(1, 3, 2));
        var a = rank(Map.of(1L, 4, 3L, 1), List.of(job)).getFirst();
        assertEquals(2, a.required());
        assertEquals(1, a.met());
        assertEquals(1, a.unknown());
        assertEquals(List.of(State.MET, State.UNKNOWN, State.BELOW),
                a.checks().stream().map(EvidenceRanker.Check::state).toList());
        // 65 * 2/3 + 30 * 0 + 5 * 1/2; 未填的必需项全达标时，优先项仍只得一半。
        assertEquals(new Range(45.8, 97.5), a.range().orElseThrow());
        var below = rank(Map.of(1L, 4, 2L, 3, 3L, 1), List.of(job)).getFirst();
        assertEquals(0, below.unknown());
        assertEquals(State.BELOW, below.checks().get(1).state());
        assertEquals(new Range(76.8, 76.8), below.range().orElseThrow());
    }

    @Test
    void fullRequiredCoverageBeatsOneShortfallEvenWithPreferredStuffing() {
        var levels = new HashMap<Long, Integer>();
        var stuffed = new ArrayList<JobSkill>();
        for (long i = 1; i <= 200; i++) {
            levels.put(i, i == 1 ? 4 : 5);
            stuffed.add(i <= 100 ? required(1, i, 5) : preferred(1, i, 5));
        }
        var partial = new Opening(1, "大量加分项", "单位", stuffed);
        var complete = opening(2, required(2, 1, 4), preferred(2, 201, 1));
        var coreOnly = opening(3, required(3, 1, 4));
        var rows = rank(levels, List.of(partial, complete, coreOnly));
        assertEquals(List.of(3L, 2L, 1L), ids(rows));
        assertEquals(new Range(100, 100), rows.getFirst().range().orElseThrow());
        assertEquals(new Range(95, 100), rows.get(1).range().orElseThrow());
        assertTrue(rows.getLast().range().orElseThrow().upper() <= 94);
    }

    @Test
    void raisingAnyLevelNeverLowersScoreAndAllCompletionsStayWithinEnvelope() {
        var jobs = List.of(opening(1, required(1, 1, 4), required(1, 2, 5), preferred(1, 3, 3)));
        for (int a = 1; a <= 5; a++) {
            var envelope = rank(Map.of(1L, a), jobs).getFirst().range().orElseThrow();
            for (int b = 1; b <= 5; b++) {
                for (int c = 1; c <= 5; c++) {
                    var levels = Map.of(1L, a, 2L, b, 3L, c);
                    var score = rank(levels, jobs).getFirst().range().orElseThrow();
                    assertEquals(score.lower(), score.upper());
                    assertTrue(envelope.lower() <= score.lower() && score.upper() <= envelope.upper());
                    for (long skill : levels.keySet()) {
                        var raised = new HashMap<>(levels);
                        raised.compute(skill, (id, level) -> Math.min(5, level + 1));
                        assertTrue(rank(raised, jobs).getFirst().range().orElseThrow().lower() >= score.lower());
                    }
                }
            }
        }
    }

    @Test
    void sparseProfilesInvalidLevelsAndMissingRequirementsNeverLoseJobs() {
        var jobs = List.of(opening(3, required(3, 1, 4), required(3, 2, 5), required(3, 3, 1)),
                opening(2, preferred(2, 1, 1)), opening(1));
        assertTrue(rank(Map.of(), List.of()).isEmpty());
        for (var levels : List.of(Map.<Long, Integer>of(), Map.of(1L, 4, 2L, 0, 3L, 6))) {
            var rows = rank(levels, jobs);
            assertEquals(List.of(1L, 2L, 3L), ids(rows));
            assertTrue(rows.stream().allMatch(a -> a.range().isEmpty()));
            assertEquals(levels.isEmpty() ? 3 : 2, rows.getLast().unknown());
        }
    }

    @Test
    void cappedDocumentFrequencySeparatesPreferredFromRequiredTerms() {
        var jobs = List.of(opening(1, required(1, 1, 1), required(1, 2, 1), required(1, 3, 1)),
                opening(2, required(2, 1, 1), required(2, 2, 1), preferred(2, 3, 1)),
                opening(3, required(3, 1, 1), preferred(3, 3, 1)));
        var checks = rank(Map.of(), jobs).getFirst().checks();
        assertEquals(1.0, checks.get(0).weight());
        assertEquals(1 + Math.log(4.0 / 3), checks.get(1).weight(), 1e-12);
        assertEquals(1.5, checks.get(2).weight());
    }

    @Test
    void deterministicTiesUseNarrowerIntervalThenJobIdNeverDisplayText() {
        var levels = Map.of(1L, 5, 2L, 1, 4L, 1);
        var wide = opening(1, preferred(1, 3, 1), required(1, 1, 1), preferred(1, 2, 1));
        var narrow = opening(2, required(2, 1, 1), preferred(2, 4, 2));
        var renamed = new Opening(3, "全栈 Python Java", "AAA", List.of(
                new JobSkill(3, 1, "与名称无关", REQUIRED, 1, BigDecimal.ONE), preferred(3, 4, 2)));
        var jobs = List.of(renamed, wide, narrow, opening(4));
        var rows = rank(levels, jobs);
        assertEquals(new Range(97.5, 97.5), rows.getFirst().range().orElseThrow());
        assertEquals(new Range(97.5, 100), rows.get(2).range().orElseThrow());
        assertEquals(List.of(2L, 3L, 1L, 4L), ids(rows));
        assertEquals(rows, rank(levels, jobs.reversed()));
        assertEquals(wide, new Opening(1, wide.title(), wide.companyName(), wide.skills().reversed()));
    }

    @Test
    void rejectsRepeatedJobsRepeatedSkillsAndInvalidRequirements() {
        var job = opening(1, required(1, 1, 5));
        assertThrows(IllegalArgumentException.class, () -> rank(Map.of(), List.of(job, job)));
        assertThrows(IllegalArgumentException.class, () -> opening(1, required(1, 1, 5), preferred(1, 1, 4)));
        assertThrows(IllegalArgumentException.class, () -> opening(1, required(2, 1, 1)));
        assertThrows(IllegalArgumentException.class, () -> opening(1, required(1, 1, 0)));
        assertThrows(IllegalArgumentException.class, () -> opening(1,
                new JobSkill(1, 1, "甲", REQUIRED, 1, BigDecimal.TEN)));
        assertThrows(IllegalArgumentException.class, () -> opening(1, required(1, 2, 4),
                new JobSkill(1, 1, "甲", null, 1, BigDecimal.ONE)));
    }
}
