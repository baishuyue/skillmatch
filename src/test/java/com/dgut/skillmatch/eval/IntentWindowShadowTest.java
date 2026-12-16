package com.dgut.skillmatch.eval;

import com.dgut.skillmatch.eval.SyntheticIntentSlate.SyntheticSnapshot;
import com.dgut.skillmatch.recommendation.IntentShortlist.Band;
import com.dgut.skillmatch.util.JsonUtils;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;

import static com.dgut.skillmatch.eval.IntentWindowShadow.*;
import static com.dgut.skillmatch.eval.IntentWindowShadow.State.*;
import static com.dgut.skillmatch.eval.SyntheticIntentSlate.Offer.*;
import static com.dgut.skillmatch.eval.SyntheticIntentSlate.Setup.*;
import static com.dgut.skillmatch.eval.SyntheticIntentSlate.freeze;
import static com.dgut.skillmatch.recommendation.IntentShortlist.Band.*;
import static org.junit.jupiter.api.Assertions.*;

class IntentWindowShadowTest {
    private static SyntheticSnapshot tail() {
        return freeze(STANDARD, SQL_OPTIONAL, OTHER_CITY, NO_CITY, WRONG_YEAR, SQL_OPTIONAL_NEWER);
    }

    @Test
    void realGraphAndOriginalTieBreaksRecoverOnlyTwoTestEngineeringOffers() {
        var snapshot = tail();
        var original = List.copyOf(snapshot.ordered());
        var bands = original.stream().map(SyntheticIntentSlate.Ranked::classify).toList();
        assertEquals(List.of(CONFLICT, REVIEW, OTHER, FOCUS, FOCUS), bands);
        assertTrue(original.get(3).represents(SQL_OPTIONAL_NEWER));
        assertTrue(original.get(4).represents(SQL_OPTIONAL));
        var outcome = compare(snapshot, 3);
        assertEquals(EVALUATED, outcome.state());
        assertEquals(new Counts(5, 3, 2, 1, 1, 1, 1, 0, 2, 2, true, false), outcome.counts());
        assertEquals(List.of(4, 5), select(bands, 3).shadow());
        assertEquals(new Counts(5, 5, 2, 1, 1, 1, 1, 2, 2, 0, false, false),
                compare(snapshot, Integer.MAX_VALUE).counts());
        assertEquals(original, snapshot.ordered());
        assertThrows(UnsupportedOperationException.class, () -> snapshot.ordered().clear());
        System.out.println(outcome.report());
    }

    @Test
    void explicitPreferenceMismatchAndPartialPrefixDoNotChangeTheRanking() {
        var adr = freeze(STANDARD, SQL_OPTIONAL, OTHER_CITY_2, OTHER_CITY);
        var result = compare(adr, 2);
        assertEquals(new Counts(3, 2, 1, 0, 2, 0, 0, 0, 1, 1, true, false), result.counts());
        assertTrue(adr.ordered().getFirst().represents(OTHER_CITY));
        var partial = freeze(STANDARD, SQL_OPTIONAL, WRONG_YEAR, EXACT, SQL_OPTIONAL_NEWER);
        assertEquals(new Counts(4, 2, 3, 0, 0, 1, 1, 1, 2, 1, false, false), compare(partial, 2).counts());
    }

    @Test
    void redisMentionAndGraphAffinityAreNotDirectSkillEvidenceAndUnknownIsNotAMatch() {
        var snapshot = freeze(STANDARD, REDIS_REQUIRED, LOW_JAVA, NO_CITY, PARTIAL_PAY,
                NO_EMPLOYMENT, NO_REQUIRED);
        assertEquals(new Counts(6, 3, 0, 6, 0, 0, 0, 0, 0, 0, false, true), compare(snapshot, 3).counts());
    }

    @Test
    void distinguishUnavailableFromAnEvaluableZero() {
        assertUnavailable(NO_REVIEWED_SNAPSHOT, compare(null, 3));
        assertUnavailable(INVALID_ARGUMENT, compare(tail(), 0));
        assertUnavailable(INVALID_ARGUMENT, compare(tail(), -1));
        assertUnavailable(NOT_CONFIGURED, compare(freeze(NO_DIRECTION, EXACT), 3));
        assertUnavailable(NO_ELIGIBLE_JOBS, compare(freeze(STANDARD), 3));
        assertUnavailable(INVALID_SNAPSHOT, compare(freeze(GRAPH_NOT_READY, EXACT), 3));
        assertUnavailable(INVALID_SNAPSHOT, compare(freeze(GRAPH_NOT_READY), 3));
        assertUnavailable(INVALID_SNAPSHOT, compare(freeze(STANDARD, EXACT, INVALID_WEIGHT), 1));
        assertUnavailable(INVALID_SNAPSHOT, compare(freeze(null, EXACT), 3));
        assertUnavailable(INVALID_SNAPSHOT, compare(freeze(STANDARD, EXACT, null), 3));
        assertUnavailable(INVALID_SNAPSHOT, compare(freeze(STANDARD, EXACT, INVALID_ID), 1));
        assertUnavailable(INVALID_SNAPSHOT, compare(freeze(STANDARD, EXACT, EXACT), 1));
    }

    @Test
    void validateEntireFrozenOrderEvenBeyondKAndRejectSameIdFromAnotherRun() {
        var s = tail();
        var rows = s.ordered();
        var mixed = new ArrayList<>(rows);
        mixed.set(4, tail().ordered().getLast());
        var repeated = new ArrayList<>(rows);
        repeated.set(4, rows.get(3));
        var missing = new ArrayList<>(rows);
        missing.set(4, null);
        for (var invalid : List.of(rows.subList(0, 3), rows.reversed(), mixed, repeated, missing)) {
            assertUnavailable(INVALID_SNAPSHOT, compare(new SyntheticSnapshot(s.source(), invalid), 3));
        }
        assertUnavailable(INVALID_SNAPSHOT, compare(new SyntheticSnapshot(null, rows), 3));
        assertUnavailable(INVALID_SNAPSHOT, compare(new SyntheticSnapshot(s.source(), null), 3));
        mixed.clear();
        assertEquals(EVALUATED, compare(s, 3).state());
    }

    private static void assertUnavailable(State expected, Outcome result) {
        assertEquals(expected, result.state());
        assertNull(result.counts());
        assertFalse(JsonUtils.parseTree(result.report()).has("counts"));
    }

    @Test
    void publicReportContainsOnlyScopeStatePromotionGuardAndAggregateScalars() {
        for (var out : List.of(compare(tail(), 3), compare(null, 3))) {
            var report = JsonUtils.parseTree(out.report());
            assertEquals("SYNTHETIC_ONLY", report.path("scope").asText());
            assertEquals(out.state().name(), report.path("state").asText());
            assertTrue(report.path("auto_promote").isBoolean());
            assertFalse(report.path("auto_promote").asBoolean());
            assertEquals(out.counts() == null ? 3 : 4, report.size());
            if (out.counts() != null) {
                var keys = new HashSet<String>();
                report.path("counts").fields().forEachRemaining(field -> {
                    keys.add(field.getKey());
                    assertTrue(field.getValue().isIntegralNumber() || field.getValue().isBoolean());
                });
                assertEquals(Set.of("reviewedVisibleTotal", "head", "focus", "review", "other", "conflict",
                        "originalHeadConflict", "baselineShown", "shadowShown", "recovered",
                        "emptyWithRecoverableFocus", "noFocus"), keys);
            }
        }
    }

    @Test
    void exhaustiveFourBandSequencesThroughLengthSix() {
        int comparisons = 0;
        for (int n = 1; n <= 6; n++) {
            for (int code = 0; code < (1 << (2 * n)); code++) {
                int pattern = code;
                var input = IntStream.range(0, n).mapToObj(i -> Band.values()[(pattern >> (2 * i)) & 3]).toList();
                var positions = IntStream.rangeClosed(1, n).filter(i -> input.get(i - 1) == FOCUS).boxed().toList();
                for (int k = 1; k <= n + 1; k++) {
                    int limit = k;
                    var selection = select(input, k);
                    var counts = selection.counts();
                    assertEquals(positions.stream().filter(p -> p <= limit).toList(), selection.baseline());
                    assertEquals(positions.stream().limit(k).toList(), selection.shadow());
                    assertEquals(selection.baseline(), selection.shadow().subList(0, counts.baselineShown()));
                    assertEquals(Math.min(k, positions.size()), counts.shadowShown());
                    assertEquals(n, counts.focus() + counts.review() + counts.other() + counts.conflict());
                    assertEquals(Collections.frequency(input.subList(0, Math.min(n, k)), CONFLICT),
                            counts.originalHeadConflict());
                    assertEquals(selection.shadow().size() - selection.baseline().size(), counts.recovered());
                    assertEquals(positions.isEmpty(), counts.noFocus());
                    assertEquals(!positions.isEmpty() && positions.getFirst() > k, counts.emptyWithRecoverableFocus());
                    comparisons++;
                }
            }
        }
        assertEquals(36408, comparisons);
    }
}
