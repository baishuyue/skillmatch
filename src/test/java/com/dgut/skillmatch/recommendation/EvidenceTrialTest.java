package com.dgut.skillmatch.recommendation;

import com.dgut.skillmatch.model.JobSkill;
import com.dgut.skillmatch.recommendation.EvidenceRanker.Opening;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.dgut.skillmatch.model.RequirementType.PREFERRED;
import static com.dgut.skillmatch.model.RequirementType.REQUIRED;
import static org.junit.jupiter.api.Assertions.*;

class EvidenceTrialTest {
    private static Opening job(long id, long... ids) {
        return new Opening(id, "岗位" + id, "公司", Arrays.stream(ids).mapToObj(skill ->
                new JobSkill(id, skill, "技能" + skill, REQUIRED, 4, BigDecimal.ONE)).toList());
    }

    private static List<Long> chosen(EvidenceTrial trial) {
        return trial.prompts().stream().map(EvidenceTrial.Prompt::id).toList();
    }

    @Test
    void sameOpeningHitTwiceCountsOnceAndDisjointSkillsCanWin() {
        var trial = EvidenceTrial.from(EvidenceRanker.rank(Map.of(),
                List.of(job(3, 3), job(1, 1, 2), job(2, 1, 2))));
        assertEquals(List.of(1L, 3L), chosen(trial));
        assertEquals(List.of(1L, 2L, 3L), trial.targets());
    }

    @Test
    void pairCanHaveValueEvenWhenNeitherSkillAloneWouldUnlockAnything() {
        var jobs = List.of(job(1, 1, 2, 3), job(2, 1, 2, 4), job(3, 1, 3, 4, 5, 6));
        var trial = EvidenceTrial.from(EvidenceRanker.rank(Map.of(), jobs));
        assertEquals(List.of(1L, 2L), chosen(trial));
        assertEquals(List.of(1L, 2L), trial.targets());
        assertTrue(trial.preview(Map.of(2L, 3)).stream().allMatch(row -> row.range().isEmpty()));
        for (int first = 1; first <= 5; first++) {
            for (int second = 1; second <= 5; second++) {
                var levels = Map.of(1L, first, 2L, second);
                var after = trial.preview(levels);
                assertEquals(EvidenceRanker.rank(levels, jobs), after);
                assertEquals(2, after.stream().filter(r -> r.range().isPresent()).count());
                assertEquals(first >= 4 && second >= 4 ? 2 : 0,
                        after.stream().filter(r -> r.met() == 2).count());
            }
        }
        assertEquals(EvidenceRanker.rank(Map.of(), jobs), trial.preview(Map.of()));
    }

    @Test
    void fewerQuestionsWinTiesAndNoPreferredOrAlreadyKnownLevelsCanBeReplaced() {
        var extra = new Opening(2, "优先", "单位", List.of(
                new JobSkill(2, 3, "丙", PREFERRED, 2, BigDecimal.ONE)));
        var trial = EvidenceTrial.from(EvidenceRanker.rank(Map.of(1L, 1),
                List.of(job(1, 1, 5, 6), extra)));
        assertEquals(List.of(5L), chosen(trial));
        assertEquals(List.of(1L), trial.targets());
        for (long invalid : List.of(1L, 3L, 6L)) {
            assertThrows(IllegalArgumentException.class, () -> trial.preview(Map.of(invalid, 4)));
        }
        assertThrows(IllegalArgumentException.class, () -> trial.preview(Map.of(5L, 0)));
        assertThrows(IllegalArgumentException.class, () -> trial.preview(Map.of(5L, 6)));
        Map<Long, Integer> invalid = new HashMap<>();
        invalid.put(5L, null);
        assertThrows(IllegalArgumentException.class, () -> trial.preview(invalid));
        var row = trial.preview(Map.of(5L, 1)).getFirst();
        assertTrue(row.range().isPresent());
        assertEquals(0, row.met(), "可评分不等于达标");
        assertEquals(1, row.unknown());
    }

    @Test
    void noUnnecessaryQuestionsForInsufficientBudgetOrAlreadyScoredJobs() {
        var trial = EvidenceTrial.from(EvidenceRanker.rank(Map.of(9L, 1),
                List.of(job(3, 9), job(2, 1, 2, 3, 4, 5), job(1))));
        assertEquals(3, trial.baseline().size());
        assertEquals(3, EvidenceTrial.remaining(trial.baseline().getLast()));
        assertTrue(trial.targets().isEmpty());
        assertTrue(trial.prompts().isEmpty());
        assertTrue(EvidenceTrial.from(List.of()).prompts().isEmpty());
    }
}
