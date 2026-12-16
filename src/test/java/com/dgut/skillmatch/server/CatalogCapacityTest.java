package com.dgut.skillmatch.server;

import com.dgut.skillmatch.catalog.CatalogClient;
import com.dgut.skillmatch.catalog.CatalogPage;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.http.HttpClient;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import static com.dgut.skillmatch.server.CatalogServerTest.get;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.jupiter.api.Assertions.*;

class CatalogCapacityTest {
    private static final CatalogPage.Window FIRST = new CatalogPage.Window(0, 5);
    private static final CatalogPage EMPTY = new CatalogPage(List.of(), null);

    /** 用栅栏而非慢 SQL 或计时断言制造 4 个确定在途的查询。 */
    private static final class Blocked implements CatalogReads.Source {
        final CountDownLatch started = new CountDownLatch(CatalogReads.PARALLEL);
        final CountDownLatch release = new CountDownLatch(1);
        final AtomicInteger calls = new AtomicInteger();

        @Override
        public CatalogPage page(CatalogPage.Window window) throws SQLException {
            calls.incrementAndGet();
            started.countDown();
            try {
                if (!release.await(15, SECONDS)) throw new SQLException("fixture timeout");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new SQLException("fixture interrupted");
            }
            return EMPTY;
        }
    }

    @Test
    void slowQueriesDoNotBlockLivenessOrLeakMetricsAndCapacityRecovers() throws Exception {
        var blocked = new Blocked();
        try (var api = new CatalogServer(0, blocked, true); var http = HttpClient.newHttpClient();
             var tasks = Executors.newFixedThreadPool(CatalogReads.PARALLEL)) {
            var callers = new ArrayList<Future<?>>();
            try {
                for (int i = 0; i < CatalogReads.PARALLEL; i++) {
                    var endpoint = i % 2 == 0 ? "/v1/jobs" : "/catalog/jobs";
                    callers.add(tasks.submit(() -> get(http, api, endpoint, 200)));
                }
                assertTrue(blocked.started.await(8, SECONDS));
                get(http, api, "/healthz", 200);
                get(http, api, "/metrics", 404);
                get(http, api, "/v1/jobs?limit=0", 400);
                for (String path : List.of("/v1/jobs", "/readyz", "/catalog/jobs")) {
                    var busy = get(http, api, path, 503);
                    assertEquals("{\"error\":\"CATALOG_BUSY\"}", busy.body());
                    assertTrue(busy.headers().firstValue("X-SkillMatch-Catalog-Policy").isEmpty());
                    assertEquals("1", busy.headers().firstValue("Retry-After").orElseThrow());
                }
                var error = assertThrows(IOException.class, () -> new CatalogClient(api.port()).page(FIRST));
                assertTrue(error.getMessage().contains("繁忙"));
                assertEquals(CatalogReads.PARALLEL, blocked.calls.get());
            } finally {
                blocked.release.countDown();
            }
            for (var caller : callers) caller.get(8, SECONDS);
            get(http, api, "/readyz", 200);
            assertEquals(EMPTY, new CatalogClient(api.port()).page(FIRST));
            get(http, api, "/catalog/jobs", 200);
            assertEquals(CatalogReads.PARALLEL + 3, blocked.calls.get());
        }
    }

    @Test
    void noExecutionSlotLeakAfterFailuresOrInterrupt() throws Exception {
        var calls = new AtomicInteger();
        var reads = new CatalogReads(w -> switch (calls.incrementAndGet()) {
            case 1 -> throw new SQLException("fixture");
            case 2 -> throw new IllegalStateException("fixture");
            default -> EMPTY;
        });
        assertThrows(SQLException.class, () -> reads.page(FIRST));
        assertThrows(IllegalStateException.class, () -> reads.page(FIRST));
        try {
            Thread.currentThread().interrupt();
            assertThrows(CatalogReads.Busy.class, () -> reads.page(FIRST));
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
        assertEquals(EMPTY, reads.page(FIRST));
        assertEquals(new CatalogReads.Snapshot(1, 2, 0, 0, 1, 0, 1, 0, 1), reads.snapshot());
    }

    @Test
    void queuedCallsHaveADeadlineAndCannotExceedBudget() throws Exception {
        var blocked = new Blocked();
        var reads = new CatalogReads(blocked);
        try (var tasks = Executors.newVirtualThreadPerTaskExecutor()) {
            var running = new ArrayList<Future<CatalogPage>>();
            try {
                for (int i = 0; i < CatalogReads.PARALLEL; i++) {
                    running.add(tasks.submit(() -> reads.page(FIRST)));
                }
                assertTrue(blocked.started.await(5, SECONDS));
                var pending = new ArrayList<Future<?>>();
                for (int i = 0; i < 2 * CatalogReads.PENDING; i++) {
                    pending.add(tasks.submit(() -> assertThrows(CatalogReads.Busy.class, () -> reads.page(FIRST))));
                }
                for (var p : pending) p.get(5, SECONDS);
                var counts = reads.snapshot();
                assertEquals(2 * CatalogReads.PENDING, counts.full() + counts.timedOut());
                assertTrue(counts.timedOut() > 0);
                assertTrue(counts.peakAdmitted() <= CatalogReads.PARALLEL + CatalogReads.PENDING);
                assertEquals(CatalogReads.PARALLEL, counts.running());
                assertEquals(CatalogReads.PARALLEL, counts.admitted());
                assertEquals(CatalogReads.PARALLEL, blocked.calls.get());
            } finally {
                blocked.release.countDown();
            }
            for (var r : running) assertEquals(EMPTY, r.get(5, SECONDS));
            assertEquals(CatalogReads.PARALLEL, reads.snapshot().succeeded());
            assertEquals(CatalogReads.PARALLEL, reads.snapshot().peakRunning());
            assertEquals(0, reads.snapshot().admitted());
        }
    }
}
