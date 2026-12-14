package com.dgut.skillmatch.intake;

import com.dgut.skillmatch.DbFixture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static com.dgut.skillmatch.intake.IntakeAdapter.*;
import static com.dgut.skillmatch.intake.IntakeAdapterTest.*;
import static com.dgut.skillmatch.intake.IntakeWorker.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class IntakeMySqlTest {
    private final String slug = "test" + UUID.randomUUID().toString().replace("-", "");
    private final String employer = "示例企业 " + slug.substring(0, 6);
    private final Grant source = grant(Provider.GREENHOUSE);
    private final Instant then = Instant.now().minusSeconds(600);

    @BeforeAll
    static void setup() throws Exception {
        DbFixture.ensureReady();
        try (var c = guarded(); var input = IntakeMySqlTest.class.getResourceAsStream("/sql/intake-v1.sql");
             var st = c.createStatement()) {
            assertNotNull(input);
            String ddl = new String(input.readAllBytes(), UTF_8).replaceAll("(?m)^--.*$", "");
            for (String sql : ddl.split(";")) if (!sql.isBlank()) st.execute(sql);
        }
    }

    private static Connection guarded() throws SQLException {
        var c = DbFixture.manager().getConnection();
        DbFixture.guard(c);
        return c;
    }

    private Grant grant(Provider provider) {
        return new Grant(new Board(provider, slug, employer), "TEST-" + slug, LocalDate.now(ZoneOffset.UTC).plusDays(2));
    }

    @AfterEach
    void cleanup() throws SQLException {
        try (var c = guarded(); var st = c.createStatement()) {
            String selector = " WHERE approval_ref='TEST-" + slug + "'";
            st.executeUpdate("DELETE FROM intake_job WHERE run_id IN (SELECT id FROM intake_run" + selector + ")");
            st.executeUpdate("DELETE FROM intake_run" + selector);
        }
    }

    private int count(Connection c, String sql) throws SQLException {
        try (var s = c.createStatement(); var rs = s.executeQuery(sql)) {
            assertTrue(rs.next());
            return rs.getInt(1);
        }
    }

    private int inQueue(Connection c) throws SQLException {
        return count(c, "SELECT COUNT(*) FROM intake_review_queue WHERE approval_ref='TEST-" + slug + "'");
    }

    private byte[] one() {
        return green(greenRow(slug, 3, "Java 工程师", then));
    }

    @Test
    void storeProvenanceDedupAcrossBoardsAndDoNotPublish() throws Exception {
        try (var c = guarded()) {
            int baseline = count(c, "SELECT COUNT(*) FROM jobs");
            var one = sync(c, source, b -> one());
            assertEquals("READY", one.status());
            assertEquals("ALREADY_ATTEMPTED", sync(c, source, b -> {throw new AssertionError();}).status());
            assertEquals("READY", sync(c, grant(Provider.ASHBY), b -> ash(slug, true, then.minusSeconds(1))).status());
            assertEquals(1, inQueue(c));
            try (var st = c.createStatement(); var rs = st.executeQuery(
                    "SELECT * FROM intake_review_queue WHERE run_id=" + one.runId())) {
                assertTrue(rs.next());
                assertEquals(source.board().key(), rs.getString("source_key"));
                assertEquals(2, rs.getInt("duplicate_count"));
                assertEquals(one.sha256(), rs.getString("payload_sha256"));
                assertEquals("Java 工程师", rs.getString("title"));
                assertEquals("广州", rs.getString("location"));
                assertEquals(then.getEpochSecond(), rs.getObject("reported_at", java.time.LocalDateTime.class)
                        .toEpochSecond(ZoneOffset.UTC));
                assertFalse(rs.next());
            }
            assertEquals(baseline, count(c, "SELECT COUNT(*) FROM jobs"));
        }
    }

    @Test
    void failedFetchLeavesLastCompleteSnapshotButOnlyUntilExpiry() throws Exception {
        try (var c = guarded(); var st = c.createStatement()) {
            var run = sync(c, source, b -> one());
            st.executeUpdate("UPDATE intake_run SET business_day=UTC_DATE()-INTERVAL 1 DAY WHERE id=" + run.runId());
            assertEquals("FAILED_FETCH", sync(c, source, b -> {throw new IOException("secret");}).status());
            assertEquals("INCOMPLETE_PRIOR", sync(c, source, b -> {throw new AssertionError();}).status());
            assertEquals(1, inQueue(c));
            st.executeUpdate("UPDATE intake_run SET fetched_at=UTC_TIMESTAMP()-INTERVAL 37 HOUR WHERE id=" + run.runId());
            assertEquals(0, inQueue(c));
        }
    }

    @Test
    void completeEmptySnapshotWithdrawsPriorCandidatesAndExpiredGrantNeverFetches() throws Exception {
        try (var c = guarded(); var st = c.createStatement()) {
            var prior = sync(c, source, b -> one());
            assertEquals(1, inQueue(c));
            st.executeUpdate("UPDATE intake_run SET business_day=UTC_DATE()-INTERVAL 1 DAY WHERE id=" + prior.runId());
            assertEquals("READY", sync(c, source, b -> green()).status());
            assertEquals(0, inQueue(c));
            var expired = new Grant(source.board(), source.approvalRef(), LocalDate.now(ZoneOffset.UTC).minusDays(1));
            assertEquals("EXPIRED", sync(c, expired, b -> {throw new AssertionError();}).status());
        }
    }

    @Test
    void grantWithdrawnDuringFetchRollsBackAllCandidateInserts() throws Exception {
        try (var c = guarded()) {
            assertThrows(SQLException.class, () -> sync(c, source, b -> {
                try (var st = c.createStatement()) {
                    assertEquals(1, st.executeUpdate("UPDATE intake_run SET approved_through=UTC_DATE()-INTERVAL 1 DAY "
                            + "WHERE approval_ref='TEST-" + slug + "'"));
                } catch (SQLException failure) {
                    throw new AssertionError(failure);
                }
                return one();
            }));
            assertTrue(c.getAutoCommit());
            assertEquals(0, count(c, "SELECT COUNT(*) FROM intake_job j JOIN intake_run r ON j.run_id=r.id "
                    + "WHERE approval_ref='TEST-" + slug + "'"));
            assertEquals(1, count(c, "SELECT COUNT(*) FROM intake_run WHERE status='FAILED' "
                    + "AND failure_code='STORE' AND approval_ref='TEST-" + slug + "'"));
        }
    }

    @Test
    void simultaneousLaunchesReserveBeforeNetwork() throws Exception {
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var calls = new AtomicInteger();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor(); var second = guarded()) {
            var first = executor.submit(() -> {
                try (var c = guarded()) {
                    return sync(c, source, b -> {
                        calls.incrementAndGet();
                        started.countDown();
                        try {
                            if (!release.await(8, TimeUnit.SECONDS)) throw new IOException("timeout");
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            throw new IOException(e);
                        }
                        return one();
                    });
                }
            });
            try {
                assertTrue(started.await(8, TimeUnit.SECONDS));
                assertEquals("INCOMPLETE_PRIOR", sync(second, source, b -> {throw new AssertionError();}).status());
                assertEquals(0, inQueue(second));
            } finally {
                release.countDown();
            }
            assertEquals("READY", first.get(8, TimeUnit.SECONDS).status());
            assertEquals(1, inQueue(second));
            assertEquals(1, calls.get());
        }
    }
}
