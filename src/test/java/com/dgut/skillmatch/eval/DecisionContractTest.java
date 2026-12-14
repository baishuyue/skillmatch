package com.dgut.skillmatch.eval;

import com.dgut.skillmatch.recommendation.ActionGuidance;
import com.dgut.skillmatch.recommendation.IntentShortlist;
import com.dgut.skillmatch.recommendation.RequirementAudit;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Predicate;

import static com.dgut.skillmatch.eval.DecisionCorpus.*;
import static org.junit.jupiter.api.Assertions.*;

/** Contract violations in fixed synthetic slates; neither user relevance nor training data. */
class DecisionContractTest {
    private static final List<List<Row>> SLATES = Arrays.stream(Domain.values())
            .flatMap(d -> Arrays.stream(Profile.values()).map(p -> slate(d, p))).toList();

    @Test
    void sameCandidatesForEveryProfileIncludingAbstentionAndTail() {
        assertEquals(12, SLATES.size());
        var seen = new HashSet<String>();
        for (var rows : SLATES) {
            assertEquals(21, rows.size());
            assertEquals(21, rows.stream().map(r -> r.job().job().id()).distinct().count());
            assertEquals(slate(rows.getFirst().domain(), Profile.FULL).stream().map(Row::job).toList(),
                    rows.stream().map(Row::job).toList());
            for (var row : rows) {
                assertTrue(seen.add(row.key()), row.key());
                assertNotNull(row.expected(), row.key());
            }
            checkOrder(rows);
            checkOrder(rows.reversed());
        }
        assertEquals(252, seen.size());
    }

    private static void checkOrder(List<Row> input) {
        var result = IntentShortlist.partition(input, DecisionContractTest::audit,
                r -> IntentShortlist.capture(r.student(), r.job()));
        checkBucket(input, result.focus(), "FOCUS");
        checkBucket(input, result.review(), "REVIEW");
        checkBucket(input, result.other(), "OTHER");
        checkBucket(input, result.conflict(), "CONFLICT");
    }

    private static void checkBucket(List<Row> input, List<Row> actual, String band) {
        var expected = input.stream().filter(r -> r.expected().band.equals(band)).map(Row::key).toList();
        assertEquals(expected, actual.stream().map(Row::key).toList(), band);
    }

    private static RequirementAudit audit(Row r) {
        var snapshot = RequirementAudit.capture(r.student(), r.job());
        assertEquals(r.job().job().id(), snapshot.jobId(), r.key());
        assertEquals(r.expected().tier, snapshot.tier().name(), r.key());
        return snapshot;
    }

    @Test
    void pairedDecisionsWithFrozenReferenceAndNoSuppressedRows() {
        var decisions = SLATES.stream().flatMap(List::stream).map(r -> {
            var audit = audit(r);
            var snapshot = IntentShortlist.capture(r.student(), r.job());
            var band = IntentShortlist.classify(audit, snapshot);
            assertEquals(r.expected().band, band.name(), r.key());
            return new Decision(r, audit.tier(), band);
        }).toList();
        report("all", decisions, d -> true, 252);
        report("head", decisions, d -> d.row.listing().ordinal() < 3, 36);
        report("tail", decisions, d -> d.row.listing().ordinal() >= 3, 216);
        for (var domain : Domain.values()) report(domain.name(), decisions, d -> d.row.domain() == domain, 84);
        for (var profile : Profile.values()) report(profile.name(), decisions, d -> d.row.profile() == profile, 63);
    }

    private record Decision(Row row, RequirementAudit.Tier tier, IntentShortlist.Band band) {}

    private static void report(String group, List<Decision> decisions, Predicate<Decision> include, int size) {
        var rows = decisions.stream().filter(include).toList();
        assertEquals(size, rows.size(), group);
        summarize("Q1-proxy", group, rows, d -> d.tier == RequirementAudit.Tier.DOCUMENTED,
                d -> d.tier == RequirementAudit.Tier.REVIEW);
        summarize("I1", group, rows, d -> d.band == IntentShortlist.Band.FOCUS,
                d -> d.band == IntentShortlist.Band.REVIEW);
    }

    private static void summarize(String arm, String group, List<Decision> rows,
                                  Predicate<Decision> select, Predicate<Decision> review) {
        int tp = 0, fp = 0, fn = 0, tn = 0, pending = 0;
        for (var row : rows) {
            boolean expected = row.row.expected().band.equals("FOCUS");
            if (select.test(row)) {
                if (expected) tp++; else fp++;
            } else {
                if (expected) fn++; else tn++;
            }
            if (review.test(row)) pending++;
        }
        int n = rows.size();
        assertEquals(n, tp + fp + fn + tn);
        System.out.printf(Locale.ROOT,
                "[D1-synthetic] %s %s n=%d TP=%d FP=%d FN=%d TN=%d errorAmongSelected=%s missed=%s selected=%s pending=%s%n",
                group, arm, n, tp, fp, fn, tn, fraction(fp, tp + fp), fraction(fn, tp + fn),
                fraction(tp + fp, n), fraction(pending, n));
    }

    private static String fraction(int numerator, int denominator) {
        return denominator == 0 ? "NA" : numerator + "/" + denominator;
    }

    @Test
    void firstActionRequiresAReasonANextStepEvidenceAndACheck() {
        Map<String, Integer> counts = new TreeMap<>();
        for (var rows : SLATES) {
            for (var row : rows) {
                var snapshot = audit(row);
                var plan = ActionGuidance.plan(snapshot);
                var expected = row.expected();
                assertEquals(expected.action, plan.kind().name(), row.key());
                if (expected.skill == 0) {
                    assertNull(plan.focus(), row.key());
                } else {
                    assertNotNull(plan.focus(), row.key());
                    assertEquals(expected.skill, plan.focus().id(), row.key());
                    assertTrue(snapshot.required().contains(plan.focus()), row.key());
                }
                for (String field : List.of(plan.reason(), plan.next(), plan.evidence(), plan.check())) {
                    assertFalse(field.isBlank(), row.key());
                }
                counts.merge(expected.action, 1, Integer::sum);
            }
        }
        assertEquals(6, counts.size());
        assertEquals(252, counts.values().stream().mapToInt(Integer::intValue).sum());
        System.out.println("[D1-synthetic] complete action contracts by expected action: " + counts);
    }
}
