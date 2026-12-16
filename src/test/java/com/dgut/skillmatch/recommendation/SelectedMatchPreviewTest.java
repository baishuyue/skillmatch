package com.dgut.skillmatch.recommendation;

import com.dgut.skillmatch.model.JobMajor;
import com.dgut.skillmatch.model.JobSkill;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.recommendation.EvidenceRanker.Opening;
import com.dgut.skillmatch.recommendation.SyntheticPreviewSource.Pool;
import org.junit.jupiter.api.Test;

import java.lang.reflect.RecordComponent;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static com.dgut.skillmatch.model.RequirementType.REQUIRED;
import static com.dgut.skillmatch.recommendation.SelectedMatchPreview.*;
import static com.dgut.skillmatch.recommendation.SyntheticPreviewSource.Pool.*;
import static com.dgut.skillmatch.recommendation.SyntheticPreviewSource.read;
import static org.junit.jupiter.api.Assertions.*;

class SelectedMatchPreviewTest {
    private static final Instant START = Instant.parse("2026-03-01T00:00:00Z");
    private static final Instant NEXT = START.plusNanos(1000);
    private static final Request ME = new Request("session-A", 7, 2, Purpose.SELF_SKILL_COMPARE);
    private static final Access OPEN = new Access(true, 1, START, START.plusSeconds(60));
    private static final Access OFF = new Access(false, 1, OPEN.from(), OPEN.until());
    private static final Access RENEWED = new Access(true, 2, OPEN.from(), OPEN.until());
    private static final Map<Long, Integer> LEVELS = Map.of(11L, 2, 12L, 1);
    private static final Profile MINE = new Profile(71, 7, 2, 1, true, 1, LEVELS);
    private static final Scope SELF = student(ME, MINE);
    private static final List<Long> BA = List.of(102L, 101L);

    private static Scope student(Request r, Profile p) {
        return new Scope(r, Role.STUDENT, true, 1, p, OPEN, OPEN);
    }

    private static Scope ratings(Map<Long, Integer> levels) {
        return student(ME, new Profile(71, 7, 2, 1, true, 1, levels));
    }

    private static SelectedMatchPreview preview(Source source) {
        return new SelectedMatchPreview(new RequestBoundSource(ME, source));
    }

    private static List<Row> compare(Frame a, Frame b) {
        var frames = new ArrayDeque<>(List.of(a, b));
        return preview(frames::removeFirst).compare(BA);
    }

    private static List<Row> stable(Scope who, Pool pool, List<Long> ids) {
        var calls = new AtomicInteger();
        var rows = preview(() -> {
            int n = calls.incrementAndGet();
            return read(n, n == 1 ? START : NEXT, who, pool);
        }).compare(ids);
        assertEquals(2, calls.get());
        assertEquals(ids, rows.stream().map(Row::jobId).toList());
        return rows;
    }

    private static void denied(Scope who) {
        var a = read(1, START, who, AB);
        var b = read(2, NEXT, who, AB);
        assertEquals(List.of(), compare(a, b));
        assertEquals(List.of(), compare(read(1, START, SELF, AB), b));
    }

    @Test
    void completeAuthorizedPoolControlsFrequencyButNotDisplayOrder() {
        var baseline = stable(SELF, AB, BA);
        assertEquals(new Row(102, "合成岗位B", "合成单位", 2, 1, 1, 0,
                Optional.of(new Interval(67.1, 67.1))), baseline.getFirst());
        for (Row r : stable(SELF, ABD, BA)) assertEquals(new Interval(65, 65), r.interval().orElseThrow());
        assertEquals(baseline, stable(SELF, AB, BA));
        assertEquals(baseline, stable(SELF, D_CHANGED, BA)); // original approval no longer applies
        var three = stable(SELF, ABD, List.of(102L, 101L, 104L));
        assertEquals(new Interval(100, 100), three.getLast().interval().orElseThrow());
    }

    @Test
    void zeroSkillMemberIsInDenominatorButNotScored() {
        var rows = stable(SELF, ABDE, List.of(105L, 102L, 101L));
        assertEquals(new Row(105, "合成岗位E", "合成单位", 0, 0, 0, 0, Optional.empty()), rows.getFirst());
        for (Row r : rows.subList(1, 3)) assertEquals(new Interval(65.4, 65.4), r.interval().orElseThrow());
    }

    @Test
    void missingRatingsAreUnknownAndHalfKnownStillScores() {
        for (var r : stable(ratings(Map.of()), AB, BA)) {
            assertEquals(new Row(r.jobId(), r.title(), r.companyName(), 2, 0, 0, 2, Optional.empty()), r);
        }
        for (var r : stable(ratings(Map.of(11L, 5)), AB, BA)) {
            assertEquals(new Row(r.jobId(), r.title(), r.companyName(), 2, 1, 0, 1,
                    Optional.of(new Interval(34.2, 100))), r);
        }
        var oneBelow = stable(ratings(Map.of(12L, 1)), AB, BA).getFirst();
        assertEquals(1, oneBelow.below());
        assertEquals(1, oneBelow.unknown());
        assertTrue(oneBelow.interval().isPresent());
    }

    @Test
    void onlyOrderedTwoOrThreeDistinctPositiveIdsMayRead() {
        var noReads = preview(() -> { throw new AssertionError("unexpected read"); });
        assertTrue(noReads.compare(null).isEmpty());
        for (var ids : List.of(List.<Long>of(), List.of(101L), List.of(101L, 101L), List.of(101L, 102L, 101L),
                List.of(101L, 102L, 104L, 105L), List.of(0L, 102L), List.of(101L, -1L), Arrays.asList(null, 102L))) {
            assertTrue(noReads.compare(ids).isEmpty());
        }
        var mutable = new ArrayList<>(BA);
        var calls = new AtomicInteger();
        var rows = preview(() -> {
            mutable.clear();
            int n = calls.incrementAndGet();
            return read(n, n == 1 ? START : NEXT, SELF, AB);
        }).compare(mutable);
        assertEquals(BA, rows.stream().map(Row::jobId).toList());
    }

    @Test
    void twoMatchingFramesForSomeoneElseNeverOverrideOriginalBinding() {
        var other = new Request("session-B", 8, 2, Purpose.SELF_SKILL_COMPARE);
        denied(student(other, new Profile(81, 8, 2, 1, true, 1, LEVELS)));
        denied(student(new Request("session-B", 7, 2, ME.purpose()), MINE));
        denied(student(new Request("session-A", 8, 2, ME.purpose()), new Profile(81, 8, 2, 1, true, 1, LEVELS)));
        denied(student(new Request("session-A", 7, 3, ME.purpose()), new Profile(71, 7, 3, 1, true, 1, LEVELS)));
        denied(student(new Request("session-A", 7, 2, null), MINE));
        var missingPurpose = new Request("session-A", 7, 2, null);
        var bad = new RequestBoundSource(missingPurpose, () -> { throw new AssertionError("unexpected read"); });
        assertTrue(new SelectedMatchPreview(bad).compare(BA).isEmpty());
    }

    @Test
    void onlyActiveStudentWithOneReadableOwnedProfile() {
        for (var role : List.of(Role.ADVISOR, Role.ADMIN)) {
            denied(new Scope(ME, role, true, 1, MINE, OPEN, OPEN));
        }
        denied(new Scope(ME, Role.STUDENT, false, 1, MINE, OPEN, OPEN));
        denied(student(ME, null));
        denied(student(ME, new Profile(7, 8, 2, 1, true, 1, LEVELS)));
        denied(student(ME, new Profile(71, 7, 3, 1, true, 1, LEVELS)));
        denied(student(ME, new Profile(71, 7, 2, 1, false, 1, Map.of())));
        for (int count : List.of(0, 2)) denied(student(ME, new Profile(71, 7, 2, count, true, 1, Map.of())));
        denied(ratings(Map.of(11L, 0)));
        denied(ratings(Map.of(11L, 2, 99L, 6)));
        denied(ratings(Map.of(-1L, 1)));
        assertThrows(NullPointerException.class, () -> ratings(null));
    }

    @Test
    void consentAndPolicyMustCoverBothReadTimes() {
        // START is inclusive in OPEN. A late grant and one expiring exactly at NEXT both fail.
        for (var access : List.of(OFF, new Access(true, 0, START, OPEN.until()),
                new Access(true, 1, NEXT, OPEN.until()), new Access(true, 1, START, NEXT))) {
            denied(new Scope(ME, Role.STUDENT, true, 1, MINE, access, OPEN));
            denied(new Scope(ME, Role.STUDENT, true, 1, MINE, OPEN, access));
        }
    }

    @Test
    void identicalScoresDoNotExcuseProfileOrRevisionChanges() {
        var first = read(1, START, SELF, AB);
        for (var change : List.of(student(ME, new Profile(72, 7, 2, 1, true, 1, LEVELS)),
                student(ME, new Profile(71, 7, 2, 1, true, 2, LEVELS)),
                new Scope(ME, Role.STUDENT, true, 2, MINE, OPEN, OPEN),
                new Scope(ME, Role.STUDENT, true, 1, MINE, RENEWED, OPEN),
                new Scope(ME, Role.STUDENT, true, 1, MINE, OPEN, RENEWED),
                ratings(Map.of(11L, 2, 12L, 1, 99L, 3)))) {
            assertEquals(List.of(), compare(first, read(2, NEXT, change, AB)));
        }
    }

    @Test
    void advancingClockIsNotAnIndependentRead() {
        var first = read(1, START, SELF, AB);
        assertTrue(compare(first, read(1, NEXT, SELF, AB)).isEmpty());
        assertTrue(compare(first, read(2, START, SELF, AB)).isEmpty());
        assertTrue(compare(read(1, NEXT, SELF, AB), read(2, START, SELF, AB)).isEmpty());
        assertTrue(compare(read(3, START, SELF, AB), read(2, NEXT, SELF, AB)).isEmpty());
        var incomplete = new Frame(2, NEXT, false, first.facts());
        assertTrue(compare(first, incomplete).isEmpty());
        assertTrue(compare(new Frame(1, START, false, first.facts()), read(2, NEXT, SELF, AB)).isEmpty());
    }

    @Test
    void unavailableSelectionAndUnselectedChangesNeverReturnPartialRows() {
        var first = read(1, START, SELF, ABD);
        assertTrue(compare(first, read(2, NEXT, SELF, AB)).isEmpty());
        assertTrue(compare(first, read(2, NEXT, SELF, ABDE)).isEmpty());
        assertTrue(compare(first, read(2, NEXT, SELF, D_CHANGED)).isEmpty());
        for (var ids : List.of(List.of(101L, 999L), List.of(102L, 101L, 105L), List.of(104L, 102L))) {
            var calls = new AtomicInteger();
            var unavailable = preview(() -> {
                if (calls.incrementAndGet() != 1) throw new AssertionError("selected outside the initial scope");
                return read(1, START, SELF, D_CHANGED);
            });
            assertEquals(List.of(), unavailable.compare(ids));
            assertEquals(1, calls.get());
        }
        var empty = new Facts(SELF, Map.of());
        assertTrue(compare(new Frame(1, START, true, empty), new Frame(2, NEXT, true, empty)).isEmpty());
    }

    private static Frame replacing(Frame frame, long key, Member value) {
        var map = new HashMap<>(frame.facts().allMatches());
        map.put(key, value);
        return new Frame(frame.snapshotSerial(), frame.utc(), true, new Facts(frame.facts().scope(), map));
    }

    @Test
    void unselectedReceiptSkillsAndMajorsAreComparedByValue() {
        var first = read(1, START, SELF, ABD);
        var last = read(2, NEXT, SELF, ABD);
        var d = last.facts().allMatches().get(104L);
        var p = d.receipt();
        var receipt = new Receipt(104, p.source(), p.grant(), p.content(), p.release(), p.released(),
                p.matchRights(), "renewed", p.approved(), p.requirements());
        var changedContent = new Receipt(104, p.source(), p.grant(), "1".repeat(64), p.release(), p.released(),
                p.matchRights(), p.review(), p.approved(), p.requirements());
        var changedTerms = new Receipt(104, p.source(), p.grant(), p.content(), p.release(), p.released(),
                p.matchRights(), p.review(), p.approved(), "2".repeat(64));
        var different = new Opening(104, d.opening().title(), d.opening().companyName(),
                List.of(new JobSkill(104, 11, "X", REQUIRED, 3, BigDecimal.ONE)));
        for (var m : List.of(new Member(d.opening(), d.majors(), receipt),
                new Member(d.opening(), d.majors(), changedContent), new Member(d.opening(), d.majors(), changedTerms),
                new Member(different, d.majors(), p),
                new Member(d.opening(), List.of(new JobMajor(104, 25, "丙", "理工", REQUIRED)), p))) {
            assertTrue(compare(first, replacing(last, 104, m)).isEmpty());
        }
    }

    @Test
    void malformedUnselectedKeyReceiptOrChildEvenIfRepeatedIsRejected() {
        var first = read(1, START, SELF, ABD);
        var last = read(2, NEXT, SELF, ABD);
        var a = first.facts().allMatches().get(101L);
        var d = first.facts().allMatches().get(104L);
        for (var m : List.of(new Member(new Opening(999, "X", "Y", List.of()), List.of(), d.receipt()),
                new Member(d.opening(), d.majors(), a.receipt()),
                new Member(d.opening(), a.majors(), d.receipt()), new Member(d.opening(), List.of(), null))) {
            assertTrue(compare(replacing(first, 104, m), replacing(last, 104, m)).isEmpty());
        }
        assertThrows(IllegalArgumentException.class, () -> new Opening(104, "X", "Y", a.opening().skills()));
    }

    @Test
    void failureInEitherReadDoesNotReturnAnEarlierOrPartialResult() {
        var calls = new AtomicInteger();
        var service = preview(() -> switch (calls.incrementAndGet()) {
            case 1, 3 -> read(1, START, SELF, AB);
            case 2 -> read(2, NEXT, SELF, AB);
            default -> throw new Exception("private source diagnostic");
        });
        assertEquals(2, service.compare(BA).size());
        assertEquals(List.of(), service.compare(BA));
        assertEquals(List.of(), service.compare(BA));
        assertEquals(5, calls.get());
        assertEquals(List.of(), preview(() -> null).compare(BA));
    }

    @Test
    void interruptedFinalReadPreservesCancellationAndReturnsNothing() {
        var calls = new AtomicInteger();
        var service = preview(() -> {
            if (calls.incrementAndGet() == 1) return read(1, START, SELF, AB);
            throw new InterruptedException();
        });
        try {
            assertEquals(List.of(), service.compare(BA));
            assertTrue(Thread.currentThread().isInterrupted());
            assertEquals(2, calls.get());
        } finally {
            Thread.interrupted(); // clear the test thread for the next case
        }
    }

    @Test
    void allCollectionsAreFrozenAndRowsContainOnlyDisplayFields() {
        var levels = new HashMap<>(LEVELS);
        var initial = read(1, START, ratings(levels), AB);
        var map = new HashMap<>(initial.facts().allMatches());
        var a = map.get(101L);
        var majors = new ArrayList<>(a.majors());
        map.put(101L, new Member(a.opening(), majors, a.receipt()));
        var first = new Frame(1, START, true, new Facts(initial.facts().scope(), map));
        levels.clear();
        map.clear();
        majors.clear();
        assertEquals(initial, first);
        var rows = compare(first, read(2, NEXT, SELF, AB));
        assertEquals(2, rows.size());
        assertThrows(UnsupportedOperationException.class, rows::clear);
        assertThrows(UnsupportedOperationException.class, () -> first.facts().allMatches().clear());
        assertThrows(UnsupportedOperationException.class, () -> first.facts().scope().profile().selfRatings().clear());
        assertThrows(UnsupportedOperationException.class, () -> a.majors().clear());
        assertThrows(UnsupportedOperationException.class, () -> a.opening().skills().clear());
        assertEquals(List.of("jobId", "title", "companyName", "required", "met", "below", "unknown", "interval"),
                Arrays.stream(Row.class.getRecordComponents()).map(RecordComponent::getName).toList());
        assertEquals(List.of("lower", "upper"),
                Arrays.stream(Interval.class.getRecordComponents()).map(RecordComponent::getName).toList());
    }
}
