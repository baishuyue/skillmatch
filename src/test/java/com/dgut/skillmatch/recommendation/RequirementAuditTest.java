package com.dgut.skillmatch.recommendation;

import com.dgut.skillmatch.model.*;
import com.dgut.skillmatch.util.JsonUtils;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static com.dgut.skillmatch.model.RequirementType.*;
import static com.dgut.skillmatch.recommendation.RequirementAudit.Status.*;
import static org.junit.jupiter.api.Assertions.*;

class RequirementAuditTest {
    private static StudentProfile student(EducationLevel education, Integer year, int level) {
        var student = new Student(8, 8, "sensitive-number", "sensitive-name", 99L, null,
                education, year, null, false);
        return new StudentProfile(student, null,
                level == 0 ? List.of() : List.of(new StudentSkill(8, 11, level, "private-note")),
                List.of(), List.of(), List.of(), null);
    }

    private static JobRequirement job(Integer min, Integer max, RequirementType importance, Long... majors) {
        var job = new Job(7, "test", 1, "test", null, null, null, EducationRequirement.BACHELOR,
                min, max, "", "", null, null, JobStatus.PUBLISHED, null, null);
        return new JobRequirement(job, "test", List.of(new JobSkill(7, 11, "Java", importance, 5, BigDecimal.valueOf(2))),
                List.of(majors).stream().map(id -> new JobMajor(7, id, "Major" + id, "STEM", REQUIRED)).toList());
    }

    @Test void boundaryYearsAndExplicitMismatch() {
        var student = student(EducationLevel.BACHELOR, 2027, 5);
        assertEquals(MET, RequirementAudit.capture(student, job(2027, null, REQUIRED)).graduation().status());
        assertEquals(MET, RequirementAudit.capture(student, job(null, 2027, REQUIRED)).graduation().status());
        assertEquals(CONFLICT, RequirementAudit.capture(student, job(null, 2026, REQUIRED)).graduation().status());
        assertEquals(CONFLICT, RequirementAudit.capture(student, job(2028, null, REQUIRED)).graduation().status());
        assertEquals(VERIFY, RequirementAudit.capture(student, job(2028, 2027, REQUIRED)).graduation().status());
        var mismatch = RequirementAudit.capture(student(EducationLevel.COLLEGE, 2027, 5), job(2027, 2027, REQUIRED));
        assertEquals(CONFLICT, mismatch.education().status());
        assertEquals(RequirementAudit.Tier.CONFLICT, mismatch.tier());
    }

    @Test void missingUnknownNotZeroAndPreferredNotRequired() {
        var audit = RequirementAudit.capture(student(null, null, 0), job(2026, null, REQUIRED));
        assertEquals(VERIFY, audit.education().status());
        assertEquals(VERIFY, audit.graduation().status());
        assertEquals(1, audit.unknownCount());
        assertNull(audit.required().getFirst().level());
        assertEquals(RequirementAudit.Tier.REVIEW, audit.tier());
        var preferred = RequirementAudit.capture(student(EducationLevel.MASTER, 2026, 5), job(null, null, PREFERRED));
        assertTrue(preferred.required().isEmpty());
        assertEquals(RequirementAudit.Tier.REVIEW, preferred.tier());
    }

    @Test void currentLevelFourOfFiveIsNotMetAndMajorsAreAlternatives() {
        var job = job(2026, 2028, REQUIRED, 1L, 99L);
        var near = RequirementAudit.capture(student(EducationLevel.MASTER, 2027, 4), job);
        assertEquals(MET, near.major().status());
        assertEquals(0, near.metCount());
        assertEquals(0, near.unknownCount());
        assertEquals(RequirementAudit.Tier.REVIEW, near.tier());
        var complete = student(EducationLevel.MASTER, 2027, 5);
        assertEquals(RequirementAudit.Tier.DOCUMENTED, RequirementAudit.capture(complete, job).tier());
        var other = RequirementAudit.capture(complete, job(2026, 2028, REQUIRED, 1L));
        assertEquals(VERIFY, other.major().status());
        assertEquals(RequirementAudit.Tier.REVIEW, other.tier());
    }

    @Test void sortedCopyIsStableAndKeepsSameTierOrder() {
        var job = job(2026, null, REQUIRED);
        var a = RequirementAudit.capture(student(EducationLevel.COLLEGE, 2026, 5), job);
        var b = RequirementAudit.capture(student(EducationLevel.BACHELOR, null, 2), job);
        var c = RequirementAudit.capture(student(EducationLevel.BACHELOR, 2026, 5), job);
        var d = RequirementAudit.capture(student(EducationLevel.BACHELOR, 2026, 4), job);
        var before = List.of(a,b,c,d);
        var after = RequirementAudit.prioritize(before, row -> row);
        assertEquals(List.of(c,b,d,a), after);
        assertEquals(List.of(a,b,c,d), before);
        assertEquals(after, RequirementAudit.prioritize(after, row -> row));
    }

    @Test void snapshotSurvivesRoundtripButRejectsInvalidAndPriorRecords() {
        var audit = RequirementAudit.capture(student(EducationLevel.MASTER, 2027, 5), job(2025, 2027, REQUIRED));
        String json = JsonUtils.toJson(Map.of("enhance", Map.of("effectiveVersion","3.0", "requirements", audit)));
        assertEquals(audit, RequirementAudit.read(detail(json)).orElseThrow());
        for (String privateData : List.of("sensitive-name", "sensitive-number", "private-note")) {
            assertFalse(json.contains(privateData));
        }
        for (String invalid : List.of("{}", "not JSON", json.replace("Q1", "Q2"), json.replace("3.0", "2.0"),
                json.replace("\"target\":5", "\"target\":6"), json.replace("\"level\":5", "\"level\":2.5"),
                json.replace("\"jobId\":7", "\"jobId\":8"), json.replace("\"required\":", "\"other\":"))) {
            assertTrue(RequirementAudit.read(detail(invalid)).isEmpty(), invalid);
        }
    }

    @Test void rejectCoercionsInHistoricalEvidenceWithoutChangingValidUnknowns() {
        var audit = RequirementAudit.capture(student(EducationLevel.MASTER, 2027, 4),
                job(2026, 2028, REQUIRED, 99L));
        String json = JsonUtils.toJson(Map.of("enhance", Map.of("effectiveVersion", "3.0", "requirements", audit)));
        assertEquals(audit, RequirementAudit.read(detail(json)).orElseThrow());
        for (String[] change : List.of(
                new String[]{"\"MET\"", "0"}, new String[]{"\"MET\"", "\"0\""},
                new String[]{"\"target\":5", "\"target\":\"5\""},
                new String[]{"\"level\":4", "\"level\":\"4\""},
                new String[]{"\"weight\":2", "\"weight\":\"2\""},
                new String[]{"\"name\":\"Java\"", "\"name\":42"},
                new String[]{"\"id\":11", "\"id\":\"11\""},
                new String[]{"\"jobId\":7", "\"jobId\":\"7\""},
                new String[]{"\"3.0\"", "3.0"})) {
            String invalid = json.replace(change[0], change[1]);
            assertNotEquals(json, invalid);
            assertTrue(RequirementAudit.read(detail(invalid)).isEmpty(), invalid);
        }
        assertEquals(1, RequirementAudit.read(detail(json.replace("\"level\":4", "\"level\":null")))
                .orElseThrow().unknownCount());
    }

    private static MatchDetail detail(String json) {
        return new MatchDetail(7, "", "", "", null, null, null, null, "[]", "[]", json,
                MatchInsights.fromExplanation(json));
    }
}
