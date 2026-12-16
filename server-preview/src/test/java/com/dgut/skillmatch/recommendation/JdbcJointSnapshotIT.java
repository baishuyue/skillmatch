package com.dgut.skillmatch.recommendation;

import com.dgut.skillmatch.recommendation.SelectedMatchPreview.Member;
import com.dgut.skillmatch.recommendation.SelectedMatchPreview.Row;
import com.dgut.skillmatch.recommendation.SyntheticPreviewSource.Pool;
import com.dgut.skillmatch.server.identity.OfflineIssuer;
import com.dgut.skillmatch.server.identity.SelfScopeGuard;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import static com.dgut.skillmatch.recommendation.JdbcFixture.change;
import static com.dgut.skillmatch.recommendation.JdbcJointSnapshotIT.Trial.*;
import static com.dgut.skillmatch.server.identity.ScopeReader.*;
import static org.junit.jupiter.api.Assertions.*;

/** Explicit, disposable MySQL only; never discovered by the default offline test suite. */
class JdbcJointSnapshotIT implements JdbcScopeReader.Probe {
    enum Trial {
        AB(Pool.AB, 67.1), ABD(Pool.ABD, 65.0), ABDE(Pool.ABDE, 65.4), UNRATED(Pool.AB, 0),
        UNREGISTERED(0,0), RESTORED, AMBIGUOUS, OTHER_PURPOSE, D_NO_AGGREGATE, A_NO_DISPLAY,
        D_DIGEST, MISSING_D, CHANGE_LEVELS(2,1), WITHDRAW(2,1), ABA(2,1), EARLIEST_END(2,2),
        SQL_FAILURE(2,2), AFTER_ROLLBACK(2,2), AFTER_CLOSE(2,2), BEFORE_ROLLBACK(2,2),
        REPLACED_D, EXTRA_E, D_CONTENT, SELECT_D, SOURCE_FUTURE, EXPIRED_REVIEW, WRONG_CLIENT(0,0),
        UNCONSUMED, WRONG_OWNER, WRONG_REVISION, DOUBLE_READ(1,1), REENTRANT(1,1), REUSE_CLOSED,
        OVERLAP, FOREIGN_THREAD;

        final int frames, attempts;
        final Pool pool;
        final double score;

        Trial() { this(1,0); }
        Trial(int frames, int attempts) { this(frames, attempts, Pool.ABD, -1); }
        Trial(Pool pool, double score) { this(2, 2, pool, score); }
        Trial(int frames, int attempts, Pool pool, double score) {
            this.frames = frames;
            this.attempts = attempts;
            this.pool = pool;
            this.score = score;
        }
    }

    private static final List<Long> BA = List.of(102L, 101L);
    private final Set<Long> sessions = new HashSet<>();
    private final List<Long> epochs = new ArrayList<>();
    private final List<Long> revisions = new ArrayList<>();
    private final List<Integer> observedLevels = new ArrayList<>();
    private final TestClock clock = new TestClock();
    private JdbcFixture db;
    private Trial trial;
    private int caseId, lookups, frames, attempts, reads, rollbacks, closed;
    private long id;
    private boolean fault, unknownColumn, jumped;
    private JdbcFixture.Event event;
    private Instant issued, deadline;
    private String tokenRef;
    private Map<Long, Member> expected;
    private Snapshot<Member> pending;

    private static final class TestClock extends Clock {
        Instant atRelease;
        @Override public Instant instant() { return atRelease == null ? Instant.now() : atRelease; }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { throw new UnsupportedOperationException(); }
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Trial.class)
    void isolatedJointRead(Trial scenario) {
        try (var fixture = new JdbcFixture()) {
            db = fixture;
            trial = scenario;
            caseId = trial.ordinal() + 1;
            issued = Instant.now().truncatedTo(ChronoUnit.SECONDS);
            deadline = issued.plusSeconds(60);
            tokenRef = "test-reference-" + caseId;
            // Choose the reviewed batch BEFORE any case data exist. No SQL row selects the Java pool.
            expected = SyntheticPreviewSource.read(1, issued, null, trial.pool).facts().allMatches();
            db.commit(this::seed);
            switch (trial) {
                case UNCONSUMED, WRONG_OWNER, WRONG_REVISION, DOUBLE_READ, REENTRANT,
                        REUSE_CLOSED, OVERLAP, FOREIGN_THREAD -> lifecycle();
                default -> assertRows(compare(OfflineIssuer.issueAt(issued, tokenRef)));
            }
            assertCounts(1, trial.frames, trial.attempts);
            assertEquals(trial == EARLIEST_END, jumped);
            assertEquals(trial == SQL_FAILURE, unknownColumn);
            assertEquals(trial == AFTER_ROLLBACK || trial == AFTER_CLOSE || trial == BEFORE_ROLLBACK, fault);
            verifyChanges();
        } catch (SQLException failure) {
            throw JdbcFixture.unavailable(failure);
        } catch (Exception failure) {
            throw new AssertionError("fixture configuration or runtime unavailable");
        }
    }

    private JdbcScopeReader reader() {
        return new JdbcScopeReader(caseId, expected, db::reader, this);
    }

    private List<Row> compare(String credential) {
        // Own the pending lease even on denial before the callback. Never release a provisional result
        // if the close itself fails. The comparison and ranking code is the unmodified M1b/M1c path.
        try (var reader = reader()) {
            int startFrame = frames;
            var guard = new SelfScopeGuard<Member, Row>(OfflineIssuer.PUBLIC, clock, reader, (bound, source, ids) -> {
                var rows = SyntheticAuthenticatedPreviewTest.preview(bound, () -> {
                    var frame = source.readFresh();
                    assertEquals(0, id, "ranking must hold no session");
                    assertEquals(frames - startFrame, frame.serial());
                    if (!frame.ratings().isEmpty()) observedLevels.add(frame.ratings().get(11L));
                    return frame;
                }, ids);
                if (trial == EARLIEST_END) {
                    assertEquals(2, rows.size());
                    assertTrue(clock.instant().isBefore(deadline) && deadline.isBefore(issued.plusSeconds(120)));
                    clock.atRelease = deadline; // Only after the last read; exact upstream expiry, JWT still valid.
                    jumped = true;
                }
                return rows;
            }, Row::jobId);
            return guard.compare(credential, trial == SELECT_D ? List.of(101L, 104L) : BA);
        } catch (SQLException cleanupFailed) {
            return List.of();
        }
    }

    private void assertRows(List<Row> rows) {
        if (trial.score < 0) {
            assertTrue(rows.isEmpty());
            return;
        }
        assertEquals(BA, rows.stream().map(Row::jobId).toList());
        for (var row : rows) {
            assertEquals(2, row.required());
            if (trial == UNRATED) {
                assertTrue(row.interval().isEmpty() && row.unknown() == 2 && row.met() == 0 && row.below() == 0);
            } else {
                assertEquals(Optional.of(new SelectedMatchPreview.Interval(trial.score, trial.score)), row.interval());
                assertTrue(row.met() == 1 && row.below() == 1 && row.unknown() == 0);
            }
        }
    }

    private void assertCounts(int expectedLookups, int expectedFrames, int expectedAttempts) {
        assertEquals(expectedLookups, lookups);
        assertEquals(expectedFrames, frames);
        assertEquals(expectedAttempts, attempts);
        assertEquals(attempts - (trial == SQL_FAILURE ? 1 : 0), reads);
        assertEquals(frames, closed);
        assertEquals(frames - (trial == BEFORE_ROLLBACK ? 1 : 0), rollbacks);
        assertEquals(lookups + frames, sessions.size());
        assertEquals(frames, revisions.size());
        assertEquals(0, id);
        assertNull(event);
    }

    private void verifyChanges() {
        if (trial == CHANGE_LEVELS) {
            assertEquals(List.of(1L, 2L), revisions);
            assertEquals(List.of(1L, 2L), epochs);
            assertEquals(List.of(2), observedLevels); // Old value despite the writer committing before the SELECT.
            var rows = compare(OfflineIssuer.issueAt(issued, tokenRef));
            assertEquals(BA, rows.stream().map(Row::jobId).toList());
            assertTrue(rows.stream().allMatch(r -> r.met() == 0 && r.below() == 2));
            assertEquals(List.of(2, 1, 1), observedLevels);
            assertCounts(2,4,3);
        } else if (trial == WITHDRAW) {
            assertEquals(List.of(1L, 2L), epochs);
            assertTrue(compare(OfflineIssuer.issueAt(issued, tokenRef)).isEmpty());
            assertCounts(2,3,1);
        } else if (trial == ABA) {
            assertEquals(List.of(1L, 3L), epochs);
            assertEquals(BA, compare(OfflineIssuer.issueAt(issued, tokenRef)).stream().map(Row::jobId).toList());
            assertCounts(2,4,3);
        }
    }

    /** Probe lease misuse directly, separately from the guarded comparisons above. */
    private void lifecycle() throws Exception {
        var ref = new TokenRef(new Subject("https://issuer.skillmatch.invalid/", "student-A"),
                "skillmatch-desktop-preview", tokenRef, issued, issued, issued.plusSeconds(120));
        Profile p;
        try (var reader = reader()) {
            assertEquals(1, reader.registrations(ref).size());
            pending = reader.readFresh(ref);
            p = pending.authority().profiles().getFirst();
            switch (trial) {
                case UNCONSUMED, REUSE_CLOSED -> { /* explicitly leave the frame pending */ }
                case WRONG_OWNER -> reject(new Profile(p.id(), 8, p.tenantId(), p.revision(), true));
                case WRONG_REVISION -> reject(new Profile(p.id(), 7, p.tenantId(), p.revision() + 1, true));
                case DOUBLE_READ, REENTRANT -> {
                    assertEquals(2, pending.ratings().read(p).size());
                    reject(p);
                }
                case OVERLAP -> assertThrows(SQLException.class, () -> reader.readFresh(ref));
                case FOREIGN_THREAD -> CompletableFuture.runAsync(() -> reject(p)).join();
                default -> fail("bad lifecycle fixture");
            }
        }
        reject(p);
    }

    private void reject(Profile p) {
        try {
            pending.ratings().read(p);
            fail("invalid lease was accepted");
        } catch (SQLException rejected) {
            assertEquals("fixture unavailable", rejected.getMessage());
        } catch (Exception unexpected) {
            fail("unexpected callback exception");
        }
    }

    private void seed(Connection c) throws SQLException {
        var until = issued.plusSeconds(240);
        change(c, 1, "INSERT INTO m1d_batch VALUES (?,1,?)", caseId, expected.size());
        if (trial != UNREGISTERED) {
            change(c, 1, """
                    INSERT INTO m1d_registration VALUES
                    (?,'https://issuer.skillmatch.invalid/',?,'student-A',?,?,?,?,
                     'session-A',7,2,1,3,71,5,5,'INTERACTIVE_SELF','SELF_SKILL_COMPARE',1,?,?)
                    """, caseId, tokenRef, trial == WRONG_CLIENT ? "other" : "skillmatch-desktop-preview",
                    issued, issued, issued.plusSeconds(120), issued, until);
        }
        change(c, 1, """
                INSERT INTO m1d_current VALUES
                (?,'https://issuer.skillmatch.invalid/','student-A',7,2,1,?,71,5,5,
                 'STUDENT',1,1,?,1,?,?,'SELF_SKILL_COMPARE',1,?,?)
                """, caseId, trial == RESTORED ? 4 : 3, trial == OTHER_PURPOSE ? "OTHER" : "SELF_SKILL_COMPARE",
                issued, until, issued, until);
        change(c, 1, "INSERT INTO m1d_profile VALUES (?,71,7,2,1,1)", caseId);
        if (trial == AMBIGUOUS) change(c, 1, "INSERT INTO m1d_profile VALUES (?,72,7,2,1,1)", caseId);
        if (trial != UNRATED) {
            change(c, 2, "INSERT INTO m1d_rating VALUES (?,7,2,71,1,11,2),(?,7,2,71,1,12,1)", caseId, caseId);
        }
        // Decoys for another owner, tenant and revision must never populate even the empty profile.
        change(c, 3, """
                INSERT INTO m1d_rating VALUES (?,8,2,81,1,21,5),(?,7,3,91,1,22,5),(?,7,2,71,99,23,5)
                """, caseId, caseId, caseId);
        List<Integer> jobs = switch (trial) {
            case AB, UNRATED, MISSING_D -> List.of(101,102);
            case REPLACED_D -> List.of(101,102,105);
            case ABDE, EXTRA_E -> List.of(101,102,104,105);
            default -> List.of(101,102,104);
        };
        for (int job : jobs) {
            boolean d = job == 104;
            change(c, 1, """
                    INSERT INTO m1d_use
                    SELECT ?,2,job_id,source_ref,grant_ref,IF(?,REPEAT('0',64),content_hash),
                           release_ref,released_utc,match_rights,review_ref,approved_utc,
                           IF(?,REPEAT('0',64),requirements_hash),?,?,?,?,?,?,
                           'SELF_SKILL_COMPARE',?,5,?,?,'SELF_SKILL_COMPARE',?,5,?,?
                    FROM m1d_approved WHERE job_id=?
                    """, caseId, d && trial == D_CONTENT, d && trial == D_DIGEST,
                    d && trial == SOURCE_FUTURE ? deadline : issued, until, until, issued,
                    d && trial == EARLIEST_END ? deadline : until, d && trial == EXPIRED_REVIEW ? issued : until,
                    !(d && trial == D_NO_AGGREGATE), issued, until,
                    !d && !(job == 101 && trial == A_NO_DISPLAY), issued, until, job);
        }
    }

    private void advanceEpoch(Connection writer) throws SQLException {
        change(writer, 1, "UPDATE m1d_batch SET auth_epoch=auth_epoch+1 WHERE case_id=?", caseId);
    }

    @Override public void preflight(long connectionId) {
        open(connectionId);
        lookups++;
        assertNotNull(db.observe(id, null));
    }

    @Override public void preflightClosed() {
        assertTrue(id > 0);
        db.gone(id);
        id = 0;
    }

    private void open(long connectionId) {
        assertEquals(0, id);
        assertTrue(connectionId > 0 && sessions.add(connectionId), "physical session must be fresh");
        id = connectionId;
    }

    @Override public void started(long connectionId, long epoch) {
        open(connectionId);
        frames++;
        epochs.add(epoch);
        event = db.observe(id, "ACTIVE");
        assertNotNull(event);
    }

    private void active() {
        assertNotNull(event);
        assertEquals(event, db.observe(id, "ACTIVE"));
    }

    @Override public void metadata(List<Profile> profiles) {
        active();
        revisions.add(profiles.size() == 1 ? profiles.getFirst().revision() : 0L);
    }

    @Override public void beforeRatings() {
        if (trial == REENTRANT) reject(pending.authority().profiles().getFirst());
        if (frames == 1 && trial == CHANGE_LEVELS) {
            db.commit(c -> {
                change(c, 2, """
                        UPDATE m1d_rating SET profile_rev=2,skill_level=1
                        WHERE case_id=? AND profile_id=71 AND skill_id IN (11,12)
                        """, caseId);
                change(c, 1, "UPDATE m1d_profile SET profile_rev=2 WHERE case_id=? AND profile_id=71", caseId);
                advanceEpoch(c);
            });
        }
        active();
    }

    @Override public boolean injectUnknownColumn() { return trial == SQL_FAILURE && frames == 2; }
    @Override public void executing() { attempts++; }
    @Override public void unknownColumn() { active(); unknownColumn = true; }
    @Override public void afterRatings() { active(); reads++; }

    private void inject(Trial when) throws SQLException {
        if (trial == when && frames == 2) {
            fault = true;
            throw new SQLException("injected cleanup error");
        }
    }

    @Override public void beforeRollback() throws SQLException {
        active();
        inject(BEFORE_ROLLBACK);
    }

    @Override public void rolledBack() throws SQLException {
        assertEquals(event, db.observe(id, "ROLLED BACK"));
        rollbacks++;
        inject(AFTER_ROLLBACK);
    }

    @Override public void disconnected() throws SQLException {
        assertTrue(id > 0);
        db.gone(id);
        id = 0;
        event = null;
        closed++;
        inject(AFTER_CLOSE);
        if (frames == 1 && trial == WITHDRAW) {
            db.commit(c -> {
                change(c, 1, "UPDATE m1d_current SET consent_ok=0,consent_rev=6 WHERE case_id=?", caseId);
                advanceEpoch(c);
            });
        }
        if (frames == 1 && trial == ABA) {
            for (boolean allowed : List.of(false, true)) {
                db.commit(c -> {
                    change(c, 1, "UPDATE m1d_use SET aggregate_ok=? WHERE case_id=? AND job_id=104", allowed, caseId);
                    advanceEpoch(c);
                });
            }
        }
    }
}
