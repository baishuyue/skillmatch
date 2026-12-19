package com.dgut.skillmatch.recommendation;

import com.dgut.skillmatch.model.*;
import com.dgut.skillmatch.util.JsonUtils;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static com.dgut.skillmatch.model.EmploymentType.*;
import static com.dgut.skillmatch.recommendation.IntentShortlist.*;
import static com.dgut.skillmatch.recommendation.IntentShortlist.Band.*;
import static com.dgut.skillmatch.recommendation.IntentShortlist.Signal.*;
import static org.junit.jupiter.api.Assertions.*;

class IntentShortlistTest {
    private static final CareerPreference WANTED = new CareerPreference(1, 8L, " 深圳 ", 5000, 8000,
            INTERNSHIP, RemotePreference.REMOTE, "private-note");

    private static StudentProfile profile(CareerPreference pref, Integer year, int level) {
        var s = new Student(1, 1, "private-no", "private-name", 12L, null,
                EducationLevel.BACHELOR, year, null, false);
        return new StudentProfile(s, null,
                level == 0 ? List.of() : List.of(new StudentSkill(1, 17, level, "private-work")),
                List.of(), List.of(), List.of(), pref);
    }

    private static JobRequirement offer(long id, long category, String city, Integer min, Integer max,
                                        EmploymentType type, WorkMode workMode) {
        var job = new Job(id, "后端实习", category, "示例", city, min, max, EducationRequirement.BACHELOR,
                2027, 2028, "", "", type, workMode, JobStatus.PUBLISHED, "SEED", null);
        var skill = new JobSkill(id, 17, "Java", RequirementType.REQUIRED, 3, BigDecimal.ONE);
        return new JobRequirement(job, "后端", List.of(skill), List.of());
    }

    private static JobRequirement exact(long id) {
        return offer(id, 8, "深圳 ", 8000, 9000, BOTH, WorkMode.REMOTE);
    }

    private static Band band(StudentProfile p, JobRequirement j) {
        return classify(RequirementAudit.capture(p, j), capture(p, j));
    }

    @Test void explicitCategoryAndCompatiblePreferencesUseClosedIntervals() {
        var p = profile(WANTED, 2028, 3);
        assertEquals(new Snapshot("I1", 7, MATCH, MATCH, MATCH, MATCH, MATCH), capture(p, exact(7)));
        assertEquals(FOCUS, band(p, exact(7)));
        assertEquals(FOCUS, band(p, offer(7, 8, "深圳", 4000, 5000, INTERNSHIP, WorkMode.REMOTE)));
        for (var job : List.of(
                offer(1, 9, "深圳", 5000, 6000, BOTH, WorkMode.REMOTE),
                offer(2, 8, "深圳市", 5000, 6000, BOTH, WorkMode.REMOTE),
                offer(3, 8, "深圳", 8001, 9000, BOTH, WorkMode.REMOTE),
                offer(4, 8, "深圳", 5000, 6000, FULL_TIME, WorkMode.REMOTE),
                offer(5, 8, "深圳", 5000, 6000, BOTH, WorkMode.HYBRID))) {
            assertEquals(OTHER, band(p, job));
            assertEquals(CONFLICT, band(profile(WANTED, 2025, 3), job));
        }
    }

    @Test void noGuessForMissingCategorySkillOrStatedButUnknownTerms() {
        var p = profile(WANTED, 2028, 3);
        for (var job : List.of(
                offer(1, 0, "深圳", 5000, 6000, BOTH, WorkMode.REMOTE),
                offer(2, 8, "  ", 5000, 6000, BOTH, WorkMode.REMOTE),
                offer(3, 8, "深圳", 8000, null, BOTH, WorkMode.REMOTE),
                offer(4, 8, "深圳", 6000, 5500, BOTH, WorkMode.REMOTE),
                offer(5, 8, "深圳", 5000, 6000, null, WorkMode.REMOTE),
                offer(6, 8, "深圳", 5000, 6000, BOTH, null),
                new JobRequirement(exact(7).job(), "后端", List.of(), List.of()))) {
            assertEquals(REVIEW, band(p, job));
        }
        var lowerOnly = new CareerPreference(1, 8L, null, 5000, null, BOTH, RemotePreference.ANY, null);
        for (var uncertain : List.of(profile(null, 2028, 5), profile(WANTED, null, 5),
                profile(WANTED, 2028, 0), profile(WANTED, 2028, 2), profile(lowerOnly, 2028, 5))) {
            assertEquals(REVIEW, band(uncertain, exact(7)));
        }
    }

    @Test void optionalPreferencesDoNotCreateFictitiousPositiveEvidence() {
        var pref = new CareerPreference(1, 8L, null, null, null, BOTH, RemotePreference.ANY, null);
        var p = profile(pref, 2027, 3);
        var job = offer(1, 8, null, null, null, null, null);
        assertEquals(new Snapshot("I1", 1, MATCH, NOT_SET, NOT_SET, NOT_SET, NOT_SET), capture(p, job));
        assertEquals(FOCUS, band(p, job));
        var missing = new CareerPreference(1, null, "Shenzhen ", null, null, null, null, null);
        var unknown = profile(missing, 2027, 3);
        var named = offer(1, 8, " shenzhen", null, null, null, null);
        assertEquals(MATCH, capture(unknown, named).city());
        assertEquals(REVIEW, band(unknown, named));
    }

    private static StudentProfile wants(Integer min, Integer max) {
        return profile(new CareerPreference(1, 8L, null, min, max, BOTH, RemotePreference.ANY, null), 2028, 3);
    }

    private static JobRequirement pays(Integer min, Integer max) {
        return offer(7, 8, "深圳", min, max, BOTH, WorkMode.REMOTE);
    }

    @Test void disclosedOpposingBoundsCanProveDisjointWithoutInventingMissingAmounts() {
        var floor = wants(10000, null);
        var ceiling = wants(null, 8000);
        for (var job : List.of(pays(null, 8000), pays(6000, 9999))) {
            assertEquals(DIFFERENT, capture(floor, job).salary());
            assertEquals(OTHER, band(floor, job));
        }
        for (var job : List.of(pays(10000, null), pays(8001, 12000))) {
            assertEquals(DIFFERENT, capture(ceiling, job).salary());
            assertEquals(OTHER, band(ceiling, job));
        }
        assertEquals(DIFFERENT, capture(wants(10000, 12000), pays(null, 9999)).salary());
        assertEquals(DIFFERENT, capture(wants(6000, 8000), pays(8001, null)).salary());
    }

    @Test void partialTouchOverlapMissingAndCorruptAmountsDoNotProveMatchOrDifference() {
        for (var job : List.of(pays(null, 10000), pays(null, 12000), pays(12000, null), pays(null, null),
                pays(-1, 8000), pays(8001, 8000), pays(null, -1))) {
            assertEquals(UNKNOWN, capture(wants(10000, null), job).salary());
        }
        assertEquals(UNKNOWN, capture(wants(null, 8000), pays(8000, null)).salary());
        assertEquals(UNKNOWN, capture(wants(1000001, null), pays(null, 8000)).salary());
        assertEquals(UNKNOWN, capture(wants(null, -1), pays(8000, null)).salary());
        assertEquals(UNKNOWN, capture(wants(12000, 11000), pays(null, 8000)).salary());
        assertEquals(NOT_SET, capture(wants(null, null), pays(10000, null)).salary());
        assertEquals(MATCH, capture(wants(8000, 10000), pays(10000, 11000)).salary());
        assertEquals(DIFFERENT, capture(wants(1, null), pays(null, 0)).salary());
        assertEquals(DIFFERENT, capture(wants(null, 999999), pays(1000000, null)).salary());
    }

    @Test void noPaddingOrReorderingAndAllRowsRecoverable() {
        var p = profile(WANTED, 2027, 3);
        var mismatch = offer(8, 2, "广州", 4000, 4500, FULL_TIME, WorkMode.HYBRID);
        var incomplete = offer(5, 8, null, 6000, 9000, BOTH, WorkMode.REMOTE);
        var rows = List.of(mismatch, incomplete, exact(9), exact(2), exact(6), exact(1));
        for (int size = 2; size <= rows.size(); size++) {
            var slate = rows.subList(0, size);
            var result = partition(slate, r -> RequirementAudit.capture(p, r), r -> capture(p, r));
            assertEquals(slate.subList(2, size), result.focus());
            assertEquals(List.of(mismatch), result.other());
            assertEquals(List.of(incomplete), result.review());
            assertTrue(result.conflict().isEmpty());
            assertThrows(UnsupportedOperationException.class, () -> result.focus().add(mismatch));
        }
        assertEquals(List.of(8L, 5L, 9L, 2L, 6L, 1L), rows.stream().map(r -> r.job().id()).toList());
        assertThrows(IllegalArgumentException.class,
                () -> classify(RequirementAudit.capture(p, exact(1)), capture(p, exact(2))));
    }

    @Test void categoricalOnlySnapshotCannotBeRecomputedFromCurrentJobOrBrokenHistory() {
        var intent = capture(profile(WANTED, 2028, 3), exact(7));
        String json = JsonUtils.toJson(Map.of("enhance", Map.of("effectiveVersion", "3.0", "intent", intent)));
        assertEquals(intent, read(detail(json)).orElseThrow());
        for (String privateData : List.of("private-", "深圳", "5000", "8000", "Java")) {
            assertFalse(json.contains(privateData));
        }
        for (String invalid : List.of("{}", "not JSON", json.replace("I1", "I2"), json.replace("3.0", "2.0"),
                json.replace("\"jobId\":7", "\"jobId\":9"), json.replace("\"jobId\":7", "\"jobId\":7.0"),
                json.replace("\"city\":\"MATCH\"", "\"city\":0"), json.replace("\"salary\"", "\"old\""),
                json.replace("\"employment\":\"MATCH\"", "\"employment\":null"))) {
            assertTrue(read(detail(invalid)).isEmpty(), invalid);
        }
    }

    private static MatchDetail detail(String json) {
        return new MatchDetail(7, "更名", "异动单位", "广州", null, null, null, null,
                "[]", "[]", json, MatchInsights.fromExplanation(json));
    }
}
