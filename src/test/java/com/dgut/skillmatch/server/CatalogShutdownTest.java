package com.dgut.skillmatch.server;

import com.dgut.skillmatch.catalog.CatalogPage;
import com.dgut.skillmatch.model.EmploymentType;
import com.dgut.skillmatch.model.WorkMode;
import org.junit.jupiter.api.Test;

import java.io.BufferedInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class CatalogShutdownTest {
    private static final CatalogPage PAGE = new CatalogPage(List.of(new CatalogPage.Item(
            41, "机械工程师", "合成单位", "东莞", EmploymentType.INTERNSHIP, WorkMode.REMOTE)), null);

    private static CompletableFuture<HttpResponse<String>> request(HttpClient c, int port, String path) {
        return c.sendAsync(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                        .version(HttpClient.Version.HTTP_1_1).timeout(Duration.ofSeconds(12)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private static void awaitListenerClosed(int port) throws Exception {
        long end = System.nanoTime() + Duration.ofSeconds(3).toNanos();
        SocketException lastProbeError = null;
        do {
            try (var socket = new Socket()) {
                socket.connect(new InetSocketAddress("127.0.0.1", port), 250);
            } catch (ConnectException refused) {
                return;
            } catch (SocketException transientError) {
                // Closing a listener can reset a pending handshake; retry until connection refusal.
                lastProbeError = transientError;
            }
            Thread.sleep(10);
        } while (System.nanoTime() < end);
        fail("listener did not refuse new connections before deadline", lastProbeError);
    }

    private static void waitFor(CountDownLatch release) throws SQLException {
        try {
            if (!release.await(12, TimeUnit.SECONDS)) throw new SQLException("fixture timed out");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new SQLException("fixture interrupted");
        }
    }

    @Test
    void completesPreviouslyAdmittedReadsWithoutAdmittingAnotherConnection() throws Exception {
        var admitted = new CountDownLatch(2);
        var release = new CountDownLatch(1);
        var calls = new AtomicInteger();
        try (var client = HttpClient.newHttpClient();
             var api = new CatalogServer(0, win -> {
                 calls.incrementAndGet();
                 admitted.countDown();
                 waitFor(release);
                 return PAGE;
             });
             var closeExecutor = Executors.newVirtualThreadPerTaskExecutor()) {
            try {
                int port = api.port();
                var jobs = request(client, port, "/v1/jobs");
                var readiness = request(client, port, "/readyz");
                assertTrue(admitted.await(5, TimeUnit.SECONDS));
                var stopped = closeExecutor.submit(api::close);
                awaitListenerClosed(port);
                assertFalse(stopped.isDone(), "an admitted page is not complete yet");
                var secondCloseEntered = new CountDownLatch(1);
                var secondClose = closeExecutor.submit(() -> {
                    secondCloseEntered.countDown();
                    api.close();
                });
                assertTrue(secondCloseEntered.await(1, TimeUnit.SECONDS));
                // A second close must not shorten the first caller's grace period.
                assertThrows(TimeoutException.class, () -> secondClose.get(100, TimeUnit.MILLISECONDS));
                release.countDown();
                var page = jobs.get(4, TimeUnit.SECONDS);
                assertEquals(200, page.statusCode());
                assertTrue(page.body().contains("机械工程师"));
                assertEquals("{\"status\":\"READY\"}", readiness.get(4, TimeUnit.SECONDS).body());
                stopped.get(7, TimeUnit.SECONDS);
                secondClose.get(2, TimeUnit.SECONDS);
                assertEquals(2, calls.get());
            } finally {
                release.countDown();
            }
        }
    }

    /** Ordinary HTTP/1.1 reuse on the same connection, with no transparent client retry. */
    private static final class PersistentClient implements AutoCloseable {
        final Socket socket = new Socket();
        final BufferedInputStream input;
        final int port;

        PersistentClient(int port) throws IOException {
            this.port = port;
            socket.connect(new InetSocketAddress("127.0.0.1", port), 1_000);
            socket.setSoTimeout(2_000);
            input = new BufferedInputStream(socket.getInputStream());
        }

        void start(String path) throws IOException {
            var bytes = ("GET " + path + " HTTP/1.1\r\nHost: 127.0.0.1:" + port + "\r\n\r\n")
                    .getBytes(StandardCharsets.US_ASCII);
            socket.getOutputStream().write(bytes);
            socket.getOutputStream().flush();
        }

        String line() throws IOException {
            var text = new StringBuilder();
            for (int b; (b = input.read()) != -1; ) {
                if (b == '\n') return text.toString();
                if (b != '\r') text.append((char) b);
            }
            if (text.isEmpty()) return null;
            throw new EOFException("HTTP response line was truncated");
        }

        String bodyFor(String status) throws IOException {
            var statusLine = line();
            assertNotNull(statusLine);
            assertTrue(statusLine.startsWith("HTTP/1.1 " + status + " "), statusLine);
            int length = -1;
            for (String line; (line = line()) != null && !line.isEmpty(); ) {
                if (line.regionMatches(true, 0, "Content-length:", 0, 15)) {
                    length = Integer.parseInt(line.substring(15).strip());
                }
            }
            assertTrue(length >= 0, "expected a Content-Length response");
            var body = input.readNBytes(length);
            assertEquals(length, body.length);
            return new String(body, StandardCharsets.UTF_8);
        }

        @Override public void close() throws IOException { socket.close(); }
    }

    @Test
    void startingDrainRejectsNewRepositoryReadsOnAlreadyOpenConnections() throws Exception {
        var admitted = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var calls = new AtomicInteger();
        try (var client = HttpClient.newHttpClient();
             var api = new CatalogServer(0, win -> {
                 calls.incrementAndGet();
                 if (win.after() == 23) {
                     admitted.countDown();
                     waitFor(release);
                 }
                 return PAGE;
             }, true);
             var apiClient = new PersistentClient(api.port());
             var browser = new PersistentClient(api.port());
             var readiness = new PersistentClient(api.port());
             var closer = Executors.newVirtualThreadPerTaskExecutor()) {
            try {
                for (var socket : List.of(apiClient, browser, readiness)) {
                    socket.start("/healthz");
                    assertEquals("{\"status\":\"UP\"}", socket.bodyFor("200"));
                }
                var active = request(client, api.port(), "/v1/jobs?after=23");
                assertTrue(admitted.await(5, TimeUnit.SECONDS));
                var close = closer.submit(api::close);
                awaitListenerClosed(api.port());
                assertFalse(close.isDone(), "the active response is still draining");

                apiClient.start("/v1/jobs");
                browser.start("/catalog/jobs");
                readiness.start("/readyz");
                for (var socket : List.of(apiClient, browser, readiness)) {
                    assertEquals("{\"error\":\"CATALOG_UNAVAILABLE\"}", socket.bodyFor("503"));
                }
                assertEquals(1, calls.get(), "only the previously admitted read reaches the source");

                release.countDown();
                var result = active.get(4, TimeUnit.SECONDS);
                assertEquals(200, result.statusCode());
                assertTrue(result.body().contains("机械工程师"));
                close.get(7, TimeUnit.SECONDS);
            } finally {
                release.countDown();
            }
        }
    }

    @Test
    void preservesExistingUnavailableResponseForAlreadyAdmittedFailure() throws Exception {
        var admitted = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var client = HttpClient.newHttpClient();
             var api = new CatalogServer(0, win -> {
                 admitted.countDown();
                 waitFor(release);
                 throw new SQLException("not-for-client");
             });
             var closeExecutor = Executors.newVirtualThreadPerTaskExecutor()) {
            try {
                var jobs = request(client, api.port(), "/v1/jobs");
                assertTrue(admitted.await(5, TimeUnit.SECONDS));
                int port = api.port();
                var stopped = closeExecutor.submit(api::close);
                awaitListenerClosed(port);
                release.countDown();
                var result = jobs.get(4, TimeUnit.SECONDS);
                assertEquals(503, result.statusCode());
                assertEquals("{\"error\":\"CATALOG_UNAVAILABLE\"}", result.body());
                stopped.get(4, TimeUnit.SECONDS);
            } finally {
                release.countDown();
            }
        }
    }

    @Test
    void aQueuedReadCannotStartWhenAnExecutingReadReleasesCapacityDuringDrain() throws Exception {
        var entering = new CountDownLatch(CatalogReads.PARALLEL);
        var release = new CountDownLatch(1);
        var calls = new AtomicInteger();
        var first = new CatalogPage.Window(0, 1);
        // Allow time to observe the queue without depending on the production 80 ms budget.
        var reads = new CatalogReads(win -> {
            calls.incrementAndGet();
            entering.countDown();
            waitFor(release);
            return PAGE;
        }, 10_000);
        try (var callers = Executors.newVirtualThreadPerTaskExecutor()) {
            try {
                var active = new ArrayList<Future<CatalogPage>>();
                for (int i = 0; i < CatalogReads.PARALLEL; i++) {
                    active.add(callers.submit(() -> reads.page(first)));
                }
                assertTrue(entering.await(5, TimeUnit.SECONDS));
                var pending = callers.submit(() -> reads.page(first));
                long end = System.nanoTime() + Duration.ofSeconds(4).toNanos();
                while (reads.snapshot().admitted() < CatalogReads.PARALLEL + 1 && System.nanoTime() < end) {
                    Thread.sleep(1);
                }
                assertEquals(CatalogReads.PARALLEL + 1, reads.snapshot().admitted());
                assertEquals(CatalogReads.PARALLEL, reads.snapshot().running());
                reads.beginDrain();
                assertThrows(CatalogReads.Draining.class, () -> reads.page(first));
                assertFalse(pending.isDone(), "the queued read has no permit yet");
                release.countDown();

                for (var running : active) assertEquals(PAGE, running.get(4, TimeUnit.SECONDS));
                var expected = assertThrows(ExecutionException.class, () -> pending.get(4, TimeUnit.SECONDS));
                assertInstanceOf(CatalogReads.Draining.class, expected.getCause());
                assertEquals(CatalogReads.PARALLEL, calls.get());
                assertEquals(new CatalogReads.Snapshot(CatalogReads.PARALLEL, 0, 0, 0, 0,
                        0, CatalogReads.PARALLEL + 1, 0, CatalogReads.PARALLEL), reads.snapshot());
            } finally {
                release.countDown();
            }
        }
    }

    @Test
    void idleServerCanBeClosedTwiceWithoutOpeningTheSource() throws Exception {
        var calls = new AtomicInteger();
        try (var api = new CatalogServer(0, win -> {
            calls.incrementAndGet();
            return PAGE;
        }); var closer = Executors.newVirtualThreadPerTaskExecutor()) {
            int port = api.port();
            closer.submit(api::close).get(7, TimeUnit.SECONDS);
            closer.submit(api::close).get(1, TimeUnit.SECONDS);
            awaitListenerClosed(port);
            assertEquals(0, calls.get());
        }
    }

    @Test
    void closeStopsWaitingForUnfinishedReadAndInterruptsWorker() throws Exception {
        var admitted = new CountDownLatch(1);
        var interrupted = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var client = HttpClient.newHttpClient();
             var api = new CatalogServer(0, win -> {
                 admitted.countDown();
                 try {
                     waitFor(release);
                 } catch (SQLException failure) {
                     if (Thread.currentThread().isInterrupted()) interrupted.countDown();
                     throw failure;
                 }
                 return PAGE;
             });
             var closer = Executors.newVirtualThreadPerTaskExecutor()) {
            try {
                var job = request(client, api.port(), "/v1/jobs");
                assertTrue(admitted.await(5, TimeUnit.SECONDS));
                closer.submit(api::close).get(9, TimeUnit.SECONDS);
                assertTrue(interrupted.await(2, TimeUnit.SECONDS));
                var failure = assertThrows(ExecutionException.class, () -> job.get(3, TimeUnit.SECONDS));
                assertInstanceOf(IOException.class, failure.getCause());
            } finally {
                release.countDown();
            }
        }
    }
}
