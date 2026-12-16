package com.dgut.skillmatch.recommendation;

import com.dgut.skillmatch.catalog.CatalogPage;
import com.dgut.skillmatch.model.JobMajor;
import com.dgut.skillmatch.model.JobSkill;
import com.dgut.skillmatch.recommendation.EvidenceRanker.Assessment;
import com.dgut.skillmatch.recommendation.EvidenceRanker.Range;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.dgut.skillmatch.model.EmploymentType.INTERNSHIP;
import static com.dgut.skillmatch.model.RequirementType.PREFERRED;
import static com.dgut.skillmatch.model.RequirementType.REQUIRED;
import static com.dgut.skillmatch.model.WorkMode.ONSITE;
import static com.dgut.skillmatch.recommendation.MatchScope.*;
import static org.junit.jupiter.api.Assertions.*;

/** Offline: post-SQL rows only. The grant joins and database clock need a separate MySQL run. */
class MatchScopeTest {
    private static final LocalDateTime START = LocalDateTime.of(2026, 1, 1, 0, 0);
    private static final LocalDateTime NOW = START.plusDays(60);
    private static final Map<Long, Integer> LEVELS = Map.of(11L, 2, 12L, 1);

    // Fixed separately from the read path. No call here can manufacture an approved hash.
    private static final Head A = approved(101, "A",
            "79ef9b5756dd45ebacfb6f17df8b3529eeae1eed90c2ac1b15018ed2dfdc012e",
            "b7852bd46a26e53a763010d2ffcd38cce97a56b962a6261dfa6805b69d6c2678");
    private static final Head B = approved(102, "B",
            "127bd55e89adf821ee61bc9a90445cdb0025a3da72c54f7fea9098729f66ee77",
            "89c781e5043f07cd2d97ccd1a172d11ca277fc697a542b4b2d2e78113c3a6059");
    private static final Head D = approved(104, "D",
            "1e8bba0caf5d4a26ee982357af55bd2fbdca264264768d5f85fc4261076b0234",
            "5f932f58220fd904f9bd652a89873d0f1703187eb015c1bee02d107e0c8d875a");
    private static final Head E = approved(105, "E",
            "5e3c38b9cf841ff6d8fcac52859765b36ebf70973cfa0e30eccfcc20670ca901",
            "06bafef2d7e811e3ccdc10b53491097f47e6d79ff58fa1048144dbee9aa7678b");

    private static Head approved(long id, String suffix, String content, String requirements) {
        var item = new CatalogPage.Item(id, "合成岗位" + suffix, "合成单位", "东莞", INTERNSHIP, ONSITE);
        return new Head(new Terms(item, 41, "开发", 3000, null, "ANY", null, 2027, START),
                new Proof("fixture-m1a", "0102030405060708090A0B0C0D0E0F10", content,
                        "public-" + suffix, START.plusDays(2), "matching-only",
                        "match-" + suffix, START.plusDays(3), requirements));
    }

    private static Skill skill(long job, long id, String name) {
        return new Skill(new JobSkill(job, id, name, REQUIRED, 2, BigDecimal.ONE), "ACTIVE");
    }

    private static final Skill X = skill(101, 11, "X");
    private static final Skill Y = skill(101, 12, "Y");
    private static final JobMajor M = new JobMajor(101, 21, "专业甲", "理工", REQUIRED);
    private static final JobMajor N = new JobMajor(101, 22, "专业乙", "理工", PREFERRED);

    private static Snapshot joint(List<Head> headers, List<Skill> skills, List<JobMajor> majors) throws SQLException {
        return freeze(NOW, headers.size() + skills.size() + majors.size(), headers, skills, majors);
    }

    private static Snapshot sample(boolean includesD) throws SQLException {
        var rows = new ArrayList<>(List.of(skill(102, 12, "Y"), X, skill(102, 11, "X"), Y));
        if (includesD) rows.add(skill(104, 11, "X"));
        return joint(includesD ? List.of(D, B, A) : List.of(A, B), rows, List.of(
                new JobMajor(102, 22, "专业乙", "理工", PREFERRED), M, N,
                new JobMajor(102, 21, "专业甲", "理工", REQUIRED)));
    }

    private static List<Assessment> pair(Snapshot one, Snapshot two) throws SQLException {
        var reads = new ArrayDeque<>(List.of(one, new Snapshot(NOW.plusSeconds(1), two.members())));
        var out = rank(LEVELS, reads::removeFirst);
        assertTrue(reads.isEmpty());
        return out;
    }

    @Test
    void removingDRequiresNewIdfNotJustRemovingItsRow() throws SQLException {
        var ab = sample(false);
        var abd = sample(true);
        var baseline = pair(ab, ab);
        assertEquals(List.of(101L, 102L), baseline.stream().map(r -> r.opening().jobId()).toList());
        for (var result : baseline) assertEquals(new Range(67.1, 67.1), result.range().orElseThrow());
        var withD = pair(abd, abd);
        assertEquals(List.of(104L, 101L, 102L), withD.stream().map(r -> r.opening().jobId()).toList());
        for (var result : withD.subList(1, 3)) assertEquals(new Range(65.0, 65.0), result.range().orElseThrow());
        assertEquals("40001", assertThrows(SQLException.class, () -> pair(abd, ab)).getSQLState());
        assertEquals("40001", assertThrows(SQLException.class, () -> pair(ab, abd)).getSQLState());
        assertEquals(baseline, pair(sample(false), sample(false)));
    }

    @Test
    void changedDStillPresentInReadButAbsentBeforeRanking() throws SQLException {
        var changed = joint(List.of(A, B, D), List.of(X, Y, skill(102, 11, "X"), skill(102, 12, "Y"),
                skill(104, 11, "X ")), List.of(M, N, new JobMajor(102, 21, "专业甲", "理工", REQUIRED),
                new JobMajor(102, 22, "专业乙", "理工", PREFERRED)));
        var ab = sample(false);
        assertEquals(pair(ab, ab), pair(changed, changed));
    }

    @Test
    void stableChildOrderExactDecimalAndImmutableProjection() throws SQLException {
        var rows = new ArrayList<>(List.of(Y, new Skill(
                new JobSkill(101, 11, "X", REQUIRED, 2, new BigDecimal("1.00")), "ACTIVE")));
        var a = joint(List.of(A), rows, List.of(N, M));
        rows.clear();
        assertEquals(joint(List.of(A), List.of(X, Y), List.of(M, N)), a);
        var member = a.members().get(101L);
        assertEquals(2, member.opening().skills().size());
        assertEquals(List.of(M, N), member.majors());
        assertThrows(UnsupportedOperationException.class, () -> member.majors().clear());
        assertThrows(UnsupportedOperationException.class, () -> a.members().clear());
    }

    @Test
    void onlyAFieldOrDictionaryChangesApprovalIsNotRefreshed() throws SQLException {
        for (var x : List.of(skill(101, 11, "x"), new Skill(X.jobSkill(), "DISABLED"),
                skill(101, 13, "X"), new Skill(new JobSkill(101, 11, "X", PREFERRED, 2, BigDecimal.ONE), "ACTIVE"),
                new Skill(new JobSkill(101, 11, "X", REQUIRED, 3, BigDecimal.ONE), "ACTIVE"),
                new Skill(new JobSkill(101, 11, "X", REQUIRED, 2, new BigDecimal("1.1")), "ACTIVE"))) {
            assertTrue(joint(List.of(A), List.of(x, Y), List.of(M, N)).members().isEmpty());
        }
        for (var m : List.of(new JobMajor(101, 21, "专业甲", "理工", PREFERRED),
                new JobMajor(101, 21, "专业丙", "理工", REQUIRED), new JobMajor(101, 21, "专业甲", "文", REQUIRED),
                new JobMajor(101, 23, "专业甲", "理工", REQUIRED))) {
            assertTrue(joint(List.of(A), List.of(X, Y), List.of(m, N)).members().isEmpty());
        }
        assertTrue(joint(List.of(A), List.of(X), List.of(M, N)).members().isEmpty());
        assertTrue(joint(List.of(A), List.of(X, Y), List.of()).members().isEmpty());
    }

    @Test
    void versionCategoryAndNullableLimitsAreBound() throws SQLException {
        var p = A.proof();
        var rotated = new Proof(p.source(), "0102030405060708090A0B0C0D0E0F11", p.content(),
                p.release(), p.released(), p.matchRights(), p.review(), p.approved(), p.requirements());
        var item = A.terms().item();
        for (var h : List.of(new Head(A.terms(), rotated),
                new Head(new Terms(item, 41, "设计", 3000, null, "ANY", null, 2027, START), p),
                new Head(new Terms(item, 41, "开发", 3000, null, "ANY", 0, 2027, START), p))) {
            assertTrue(joint(List.of(h), List.of(X, Y), List.of(M, N)).members().isEmpty());
        }
    }

    @Test
    void approvedEmptyRequirementsAreNotMissingData() throws SQLException {
        var snapshot = joint(List.of(E), List.of(), List.of());
        var result = pair(snapshot, snapshot);
        assertEquals(1, result.size());
        assertTrue(result.getFirst().range().isEmpty());
        var empty = joint(List.of(), List.of(), List.of());
        assertTrue(pair(empty, empty).isEmpty());
    }

    @Test
    void incompleteDuplicateOrInvalidRowsAreNotAnEmptySet() {
        assertThrows(SQLException.class, () -> freeze(NOW, 2, List.of(A), List.of(), List.of()));
        assertThrows(SQLException.class, () -> joint(List.of(A, A), List.of(), List.of()));
        assertThrows(SQLException.class, () -> joint(List.of(), List.of(X), List.of()));
        assertThrows(SQLException.class, () -> joint(List.of(A), List.of(X, X), List.of()));
        assertThrows(SQLException.class, () -> joint(List.of(A), List.of(), List.of(M, M)));
        assertThrows(SQLException.class, () -> joint(List.of(A), List.of(skill(101, 11, null)), List.of()));
        assertThrows(SQLException.class, () -> joint(List.of(A), List.of(), List.of(
                new JobMajor(101, 21, null, "理工", REQUIRED))));
        var lossy = new Skill(new JobSkill(101, 11, "X", REQUIRED, 2, new BigDecimal("1.01")), "ACTIVE");
        assertThrows(SQLException.class, () -> joint(List.of(A), List.of(lossy), List.of()));
    }

    @Test
    void staleReadOrFailureCannotReturnPreviousResults() throws SQLException {
        var ab = sample(false);
        assertThrows(SQLException.class, () -> rank(LEVELS, () -> ab));
        assertThrows(SQLException.class, () -> rank(LEVELS, () -> { throw new SQLException("offline"); }));
        var queue = new ArrayDeque<>(List.of(ab));
        assertThrows(SQLException.class, () -> rank(LEVELS, () -> {
            if (queue.isEmpty()) throw new SQLException("offline");
            return queue.removeFirst();
        }));
    }
}
