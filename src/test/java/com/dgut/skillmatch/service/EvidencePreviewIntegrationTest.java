package com.dgut.skillmatch.service;

import com.dgut.skillmatch.DbFixture;
import com.dgut.skillmatch.config.AppConfig;
import com.dgut.skillmatch.database.TransactionManager;
import com.dgut.skillmatch.exception.AuthenticationException;
import com.dgut.skillmatch.exception.AuthorizationException;
import com.dgut.skillmatch.model.Job;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.model.UserStatus;
import com.dgut.skillmatch.recommendation.AlgorithmVersion;
import com.dgut.skillmatch.recommendation.EvidenceRanker.State;
import com.dgut.skillmatch.recommendation.EvidenceTrial;
import com.dgut.skillmatch.repository.AuditLogDao;
import com.dgut.skillmatch.repository.CareerPreferenceDao;
import com.dgut.skillmatch.repository.CertificateDao;
import com.dgut.skillmatch.repository.ExperienceDao;
import com.dgut.skillmatch.repository.JobCategoryDao;
import com.dgut.skillmatch.repository.JobDao;
import com.dgut.skillmatch.repository.JobMajorDao;
import com.dgut.skillmatch.repository.JobSkillDao;
import com.dgut.skillmatch.repository.MajorDao;
import com.dgut.skillmatch.repository.MatchResultDao;
import com.dgut.skillmatch.repository.ProjectDao;
import com.dgut.skillmatch.repository.RecommendationRunDao;
import com.dgut.skillmatch.repository.StudentDao;
import com.dgut.skillmatch.repository.StudentSkillDao;
import com.dgut.skillmatch.repository.UserDao;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EvidencePreviewIntegrationTest {
    private RecommendationService service;

    @BeforeEach
    void setUp() {
        DbFixture.wipeTestRows();
        var db = DbFixture.manager();
        service = new RecommendationService(new AccessService(new UserDao(db), new StudentDao(db)),
                new TransactionManager(db), AppConfig.load(), new StudentDao(db), new MajorDao(db),
                new StudentSkillDao(db), new ProjectDao(db), new ExperienceDao(db), new CertificateDao(db),
                new CareerPreferenceDao(db), new JobDao(db), new JobSkillDao(db), new JobMajorDao(db),
                new JobCategoryDao(db), new RecommendationRunDao(db), new MatchResultDao(db), new AuditLogDao(db));
    }

    @AfterEach
    void tearDown() {
        DbFixture.wipeTestRows();
    }

    private static Session user(String username, Role role) {
        long id = DbFixture.insertTestUser(username, role, "测试");
        return new Session(id, username, role, "测试");
    }

    private static List<Integer> counts() {
        return List.of("recommendation_runs", "match_results", "job_interests",
                        "application_events", "audit_logs", "student_skills")
                .stream().map(t -> DbFixture.count(t, null)).toList();
    }

    @Test
    void activeStudentsOnlyAndNoPersistedAlgorithmVersion() {
        assertThrows(AuthenticationException.class, () -> service.previewEvidence(null));
        for (var role : List.of(Role.ADVISOR, Role.ADMIN)) {
            var other = user("t-e1-" + role, role);
            assertThrows(AuthorizationException.class, () -> service.previewEvidence(other));
        }
        var student = user("t-e1-inactive", Role.STUDENT);
        DbFixture.setUserStatusRaw(student.userId(), UserStatus.DISABLED);
        assertThrows(AuthenticationException.class, () -> service.previewEvidence(student));
        assertEquals("3.0", AppConfig.load().algorithmVersion());
        assertThrows(IllegalArgumentException.class, () -> AlgorithmVersion.fromCode("E1"));
    }

    @Test
    void fullPublishedSlateEvenBeforeProfileExistsAndNoWrites() {
        var student = user("t-e1-new", Role.STUDENT);
        var published = new JobDao(DbFixture.manager()).listPublishedForMatching().stream()
                .map(Job::id).sorted().toList();
        assertTrue(DbFixture.count("jobs", "WHERE status <> 'PUBLISHED'") > 0);
        assertEquals(10, published.size());
        var before = counts();
        var empty = service.previewEvidence(student);
        assertEquals(published, empty.stream().map(a -> a.opening().jobId()).toList());
        assertTrue(empty.stream().allMatch(a -> a.range().isEmpty()));
        assertEquals(before, counts());
        DbFixture.insertTestStudent(student.userId(), "E1NEW", "测试", false);
        assertEquals(empty, service.previewEvidence(student));
    }

    @Test
    void guidedPreviewForEmptyProfileIsTemporaryAndKeepsEveryOpening() {
        var student = user("t-e1-trial", Role.STUDENT);
        long id = DbFixture.insertTestStudent(student.userId(), "E1TRIAL", "试算", false);
        var before = counts();
        var initial = service.previewEvidence(student);
        var trial = EvidenceTrial.from(initial);
        assertEquals(List.of(1L, 24L), trial.prompts().stream().map(EvidenceTrial.Prompt::id).toList());
        assertEquals(List.of(1L, 2L), trial.targets());
        var simulated = trial.preview(Map.of(1L, 1, 24L, 1));
        assertEquals(10, simulated.size());
        assertEquals(2, simulated.stream().filter(r -> r.range().isPresent()).count());
        assertTrue(simulated.stream().allMatch(r -> r.met() == 0));
        assertEquals(initial, service.previewEvidence(student));
        assertEquals(before, counts());
        assertTrue(new StudentSkillDao(DbFixture.manager()).listByStudent(id).isEmpty());
    }

    @Test
    void noCrossStudentGraphHintOrTextEvidenceAndNoWritesOnRepeat() {
        var me = user("t-e1-me", Role.STUDENT);
        long id = DbFixture.insertTestStudent(me.userId(), "E1ME", "甲", false);
        var other = user("t-e1-other", Role.STUDENT);
        long otherId = DbFixture.insertTestStudent(other.userId(), "E1OTHER", "乙", true);
        DbFixture.insertTestStudentSkill(otherId, 9, 5);
        DbFixture.insertTestStudentSkill(id, 1, 4);
        DbFixture.insertTestStudentSkill(id, 24, 3);
        var initial = service.previewEvidence(me);
        var db = DbFixture.manager();
        db.withConn(conn -> {
            DbFixture.guard(conn);
            new StudentSkillDao(db).upsert(conn, id, 1, 4, "Spring Boot、Redis、Git 都能独立使用");
            new ProjectDao(db).insert(conn, id, "练习", "开发", "Spring Boot, Redis", "Git",
                    null, null, null);
            new ExperienceDao(db).insert(conn, id, "示例", "实习", null, null, "Spring Boot Redis");
        });
        var before = counts();
        assertTrue(service.previewEvidence(other).stream().flatMap(r -> r.checks().stream())
                .anyMatch(c -> c.requirement().skillId() == 9 && c.state() == State.MET));
        var rows = service.previewEvidence(me);
        assertEquals(initial, rows);
        assertEquals(before, counts());
        var java = rows.stream().filter(r -> r.opening().jobId() == 1).findFirst().orElseThrow();
        assertEquals(2, java.met());
        assertEquals(2, java.unknown());
        assertTrue(java.range().isPresent());
        var declared = Map.of(1L, 4, 24L, 3);
        rows.forEach(r -> r.checks().forEach(c ->
                assertEquals(declared.get(c.requirement().skillId()), c.level())));
    }
}
