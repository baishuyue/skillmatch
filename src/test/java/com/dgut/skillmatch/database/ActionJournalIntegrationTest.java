package com.dgut.skillmatch.database;

import com.dgut.skillmatch.exception.AuthenticationException;
import com.dgut.skillmatch.exception.AuthorizationException;
import com.dgut.skillmatch.exception.ValidationException;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.recommendation.ActionGuidance.Kind;
import com.dgut.skillmatch.recommendation.RequirementAudit;
import com.dgut.skillmatch.recommendation.RequirementAudit.Check;
import com.dgut.skillmatch.recommendation.RequirementAudit.Skill;
import com.dgut.skillmatch.recommendation.RequirementAudit.Status;
import com.dgut.skillmatch.repository.StudentDao;
import com.dgut.skillmatch.repository.UserDao;
import com.dgut.skillmatch.service.AccessService;
import com.dgut.skillmatch.service.ActionJournalService;
import com.dgut.skillmatch.service.ActionJournalService.Entry;
import com.dgut.skillmatch.service.ActionJournalService.Proof;
import com.dgut.skillmatch.service.ActionJournalService.State;
import com.dgut.skillmatch.service.Session;
import com.dgut.skillmatch.util.JsonUtils;
import com.dgut.skillmatch.util.SqlScriptRunner;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static com.dgut.skillmatch.database.SchemaBootstrapIntegrationTest.inNewTestDatabase;
import static com.dgut.skillmatch.database.SchemaBootstrapIntegrationTest.scalar;
import static org.junit.jupiter.api.Assertions.*;

/** 仅在每条用例新建的随机隔离库安装可选表。伪造 Q1 测边界，非用户成果或真实效果样本。 */
class ActionJournalIntegrationTest {
    private static final Proof ALL = new Proof(true, true, true);
    private static final Proof PARTIAL = new Proof(true, false, true);
    private static final Check NONE = new Check("未列", Status.UNLISTED);
    private static final String MIGRATION = "/sql/action-journal-v1.sql";

    @Test
    void exactSevenDayBoundaryUsesServerTimeAndNotWhenThePageIsReopened() {
        var start = LocalDateTime.of(2028, 2, 25, 12, 0);
        var due = start.plusHours(168);
        assertEquals(State.OPEN, new Entry(1, 0, Kind.PRACTICE, 9, PARTIAL, start, null, due).state());
        assertEquals(State.OVERDUE, new Entry(1, 0, Kind.PRACTICE, 9, PARTIAL, start, null, due.plusNanos(1000)).state());
        assertEquals(State.WITHIN_WEEK, new Entry(1, 1, Kind.PRACTICE, 9, ALL, start, due, due.plusDays(8)).state());
        assertEquals(State.AFTER_WEEK, new Entry(1, 1, Kind.PRACTICE, 9, ALL, start, due.plusNanos(1000), due.plusDays(8)).state());
    }

    @Test
    void startupNeverInstallsJournalAndOnlyEligibleSnapshotsCanStart() throws Exception {
        inNewTestDatabase(db -> {
            var f = new Fixture(db);
            long j = f.job;
            f.match(1, 2, NONE);
            f.match(2, null, NONE);
            f.match(3, 2, new Check("本科", Status.CONFLICT));
            f.match(4, 3, NONE);
            f.match(5, 2, new Check("本科", Status.VERIFY));
            assertFalse(f.journal.view(f.me, 1, j).available());
            assertTrue(f.journal.history(f.me, Long.MAX_VALUE).isEmpty());
            assertThrows(ValidationException.class, () -> f.journal.start(f.me, 1, j));
            assertEquals(27, scalar(db, "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE()"));
            f.install();
            assertTrue(f.journal.view(f.me, 1, j).available());
            assertNull(f.journal.view(f.me, 1, j).entry());
            for (long run : List.of(2L, 3L, 5L)) {
                assertThrows(ValidationException.class, () -> f.journal.start(f.me, run, j));
            }
            assertEquals(0, scalar(db, "SELECT COUNT(*) FROM action_journal"));
            assertEquals(Kind.PORTFOLIO, f.journal.start(f.me, 4, j).kind());
            f.install();
            new SchemaInitializer(db, "demo").initialize();
            assertEquals(1, scalar(db, "SELECT COUNT(*) FROM action_journal"));
            f.sql("DELETE FROM recommendation_runs WHERE id=4");
            assertEquals(0, scalar(db, "SELECT COUNT(*) FROM action_journal"));
        });
    }

    @Test
    void knownIdsNeverGiveOtherAccountsOrStaffAccessEvenWithAdvisorSharing() throws Exception {
        inNewTestDatabase(db -> {
            var f = new Fixture(db);
            f.install();
            f.match(1, 2, NONE);
            var svc = f.journal;
            var e = svc.start(f.me, 1, f.job);
            assertEquals(1, scalar(db, "SELECT share_with_advisor FROM students WHERE id=" + f.student));
            assertThrows(AuthenticationException.class, () -> svc.view(null, 1, f.job));
            for (var session : List.of(f.user("student02"), f.user("admin"), f.user("advisor"))) {
                assertThrows(AuthorizationException.class, () -> svc.view(session, 1, f.job));
                assertThrows(AuthorizationException.class, () -> svc.start(session, 1, f.job));
                assertThrows(AuthorizationException.class, () -> svc.save(session, 1, f.job, e.id(), 0, ALL));
                assertThrows(AuthorizationException.class, () -> svc.clear(session, 1, f.job, e.id(), 0));
                if (session.role() == Role.STUDENT) assertTrue(svc.history(session, Long.MAX_VALUE).isEmpty());
                else assertThrows(AuthorizationException.class, () -> svc.history(session, Long.MAX_VALUE));
            }
            assertThrows(AuthorizationException.class, () -> svc.view(f.me, 1, f.job + 10));
            f.sql("UPDATE users SET role='ADVISOR' WHERE username='student01'");
            assertThrows(AuthorizationException.class, () -> svc.view(f.me, 1, f.job));
            f.sql("UPDATE users SET role='STUDENT',status='DISABLED' WHERE username='student01'");
            assertThrows(AuthenticationException.class, () -> svc.save(f.me, 1, f.job, e.id(), 0, ALL));
            assertEquals(0, scalar(db, "SELECT revision FROM action_journal"));
        });
    }

    @Test
    void duplicateStartsCannotRestartClockAndStaleClientsCannotOverwriteOrDelete() throws Exception {
        inNewTestDatabase(db -> {
            var f = new Fixture(db);
            f.install();
            f.match(1, 2, NONE);
            var svc = f.journal;
            long j = f.job;
            int before = scalar(db, "SELECT SUM(level) FROM student_skills");
            try (var pool = Executors.newFixedThreadPool(4)) {
                Callable<Entry> start = () -> svc.start(f.me, 1, j);
                var futures = pool.invokeAll(List.of(start, start, start, start), 15, TimeUnit.SECONDS);
                var first = futures.getFirst().get();
                for (var result : futures) {
                    assertEquals(first.id(), result.get().id());
                    assertEquals(first.startedUtc(), result.get().startedUtc());
                }
            }
            var view = svc.view(f.me, 1, j);
            long id = view.entry().id();
            assertEquals("Redis", view.focus().skillName());
            assertTrue(view.focus().check().contains("缓存"));
            assertEquals(Kind.PRACTICE, view.focus().kind());
            var ready = svc.save(f.me, 1, j, id, 0, ALL);
            assertEquals(State.WITHIN_WEEK, ready.state());
            assertEquals(ready.readyUtc(), svc.save(f.me, 1, j, id, 1, ALL).readyUtc());
            assertThrows(ValidationException.class, () -> svc.save(f.me, 1, j, id, 0, PARTIAL));
            assertThrows(ValidationException.class, () -> svc.clear(f.me, 1, j, id, 0));
            assertNull(svc.save(f.me, 1, j, id, 1, PARTIAL).readyUtc());
            f.sql("UPDATE action_journal SET started_utc=UTC_TIMESTAMP(6)-INTERVAL 8 DAY");
            assertEquals(State.OVERDUE, svc.start(f.me, 1, j).state());
            assertEquals(State.AFTER_WEEK, svc.save(f.me, 1, j, id, 2, ALL).state());
            svc.clear(f.me, 1, j, id, 3);
            assertNotEquals(id, svc.start(f.me, 1, j).id());
            assertThrows(ValidationException.class, () -> svc.clear(f.me, 1, j, id, 0));
            assertEquals(before, scalar(db, "SELECT SUM(level) FROM student_skills"));
            assertEquals(72, scalar(db, "SELECT total_score FROM match_results WHERE run_id=1"));
            assertEquals(0, scalar(db, "SELECT COUNT(*) FROM learning_paths"));
        });
    }

    @Test
    void historyPaginatesAndObsoleteAdviceCanBeDeletedButNeverRetargeted() throws Exception {
        inNewTestDatabase(db -> {
            var f = new Fixture(db);
            f.install();
            for (int run = 1; run <= 8; run++) {
                f.match(run, 2, NONE);
                f.journal.start(f.me, run, f.job);
            }
            var first = f.journal.history(f.me, Long.MAX_VALUE);
            assertEquals(6, first.size());
            assertEquals(8, first.getFirst().runId());
            var last = f.journal.history(f.me, first.getLast().entry().id());
            assertEquals(2, last.size());
            var e = last.getLast().entry();
            f.sql("UPDATE match_results SET explanation=JSON_OBJECT() WHERE run_id=1");
            assertNull(f.journal.view(f.me, 1, f.job).focus());
            assertThrows(ValidationException.class, () -> f.journal.start(f.me, 1, f.job));
            assertThrows(ValidationException.class, () -> f.journal.save(f.me, 1, f.job, e.id(), 0, ALL));
            f.journal.clear(f.me, 1, f.job, e.id(), 0);
            assertEquals(7, scalar(db, "SELECT COUNT(*) FROM action_journal"));
        });
    }

    private static final class Fixture {
        final ConnectionManager db;
        final Session me;
        final long student;
        final long job;
        final ActionJournalService journal;

        Fixture(ConnectionManager db) {
            this.db = db;
            new SchemaInitializer(db, "demo").initialize();
            var students = new StudentDao(db);
            me = user("student01");
            student = students.findByUserId(me.userId()).orElseThrow().id();
            job = scalar(db, "SELECT MIN(id) FROM jobs");
            journal = new ActionJournalService(new AccessService(new UserDao(db), students), new TransactionManager(db));
        }

        Session user(String username) {
            var user = new UserDao(db).findAuthByUsername(username).orElseThrow();
            return new Session(user.id(), user.username(), user.role(), user.realName());
        }

        void install() {
            db.withConn(c -> { SqlScriptRunner.runResource(c, MIGRATION); });
        }

        void sql(String sql) {
            db.withConn(c -> { SqlScriptRunner.run(c, sql); });
        }

        void match(int run, Integer level, Check check) {
            var snapshot = new RequirementAudit("Q1", job, check, NONE, NONE,
                    List.of(new Skill(9, "Redis", 3, level, BigDecimal.ONE)));
            String json = JsonUtils.toJson(Map.of("enhance", Map.of("effectiveVersion", "3.0", "requirements", snapshot)));
            sql("INSERT INTO recommendation_runs (id, student_id, algorithm_version, profile_hash) VALUES ("
                    + run + "," + student + ",'3.0','fixture')");
            db.withConn(c -> {
                try (var ps = c.prepareStatement("""
                        INSERT INTO match_results (run_id,student_id,job_id,total_score,skill_score,preference_score,
                            background_score,experience_score,potential_score,confidence,match_level,strengths,gaps,explanation)
                        VALUES (?,?,?,72,0,0,0,0,0,0.9,'GOOD','[]','[]',?)
                        """)) {
                    ps.setInt(1, run);
                    ps.setLong(2, student);
                    ps.setLong(3, job);
                    ps.setString(4, json);
                    ps.executeUpdate();
                }
            });
        }
    }
}
