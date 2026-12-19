package com.dgut.skillmatch.intake;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static com.dgut.skillmatch.intake.IntakeAdapter.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.*;

class IntakeAdapterTest {
    private static final Instant NOW = Instant.parse("2026-12-14T08:00:00Z");
    private static final Board GREEN = new Board(Provider.GREENHOUSE, "example", "示例企业");
    private static final Board ASH = new Board(Provider.ASHBY, "example", "示例企业");

    static String greenRow(String board, long id, String title, Instant at) {
        return """
                {"id":%d,"title":"%s","location":{"name":"广州"},"updated_at":"%s",
                 "absolute_url":"https://job-boards.greenhouse.io/%s/jobs/%d"}
                """.formatted(id, title, at, board, id).strip();
    }

    static byte[] green(String... rows) {
        return ("{\"jobs\":[" + String.join(",", rows) + "],\"meta\":{\"total\":" + rows.length + "}}").getBytes(UTF_8);
    }

    static byte[] ash(String board, boolean listed, Instant at) {
        return """
                {"apiVersion":"1","jobs":[{"title":"JAVA 工程师","location":"广州","isListed":%s,
                 "publishedAt":"%s","jobUrl":"https://jobs.ashbyhq.com/%s/12345678-1234-1234-1234-123456789abc",
                 "descriptionPlain":"not stored","applyUrl":"https://invalid.example/application"}]}
                """.formatted(listed, at, board).getBytes(UTF_8);
    }

    @Test
    void bothOfficialShapesAndCaseNormalizedFingerprint() throws Exception {
        var a = parse(GREEN, green(greenRow("example", 2, " Ｊava   工程师 ", NOW)), NOW);
        var b = parse(ASH, ash("example", true, NOW), NOW);
        assertEquals("Java 工程师", a.accepted().getFirst().title());
        assertEquals("2", a.accepted().getFirst().externalId());
        assertEquals(a.accepted().getFirst().fingerprint(), b.accepted().getFirst().fingerprint());
        assertNotEquals(a.digest(), b.digest());
        assertEquals("https://boards-api.greenhouse.io/v1/boards/example/jobs", GREEN.endpoint().toString());
        assertEquals("https://api.ashbyhq.com/posting-api/job-board/example", ASH.endpoint().toString());
        assertEquals(1, parse(ASH, ash("example", false, NOW), NOW).rejected().get("UNLISTED"));
    }

    @Test
    void acceptedPlusRejectionReasonsAlwaysReconcile() throws Exception {
        String good = greenRow("example", 1, "Java 工程师", NOW);
        byte[] payload = green(good, good, greenRow("example", 2, "工程师 微信", NOW),
                greenRow("example", 3, "工程师", NOW.plusSeconds(1)), greenRow("example", 4, "工程师", NOW.minusSeconds(91*86400)),
                greenRow("other", 5, "工程师", NOW), greenRow("example", 6, "A@example.com", NOW), "{}");
        var report = parse(GREEN, payload, NOW);
        assertEquals(8, report.received());
        assertEquals(1, report.accepted().size());
        assertEquals(Map.of("DUPLICATE_ID", 1, "METADATA", 2, "FUTURE", 1, "STALE", 1, "LINK", 1, "ID", 1),
                report.rejected());
        assertEquals(64, report.digest().length());
        assertEquals(report, parse(GREEN, payload, NOW));
        assertThrows(IOException.class, () -> parse(GREEN, green(good, good.replace("Java", "Python")), NOW));
    }

    @Test
    void invalidDuplicatesCannotRescueWithdrawnJobsAndPlaceholdersAreRejected() throws Exception {
        var root = JSON.createObjectNode().put("apiVersion", "1");
        for (boolean firstListed : new boolean[]{true, false}) {
            var jobs = root.putArray("jobs");
            jobs.add(JSON.readTree(ash("example", firstListed, NOW)).path("jobs").get(0));
            jobs.add(JSON.readTree(ash("example", !firstListed, NOW)).path("jobs").get(0));
            var result = parse(ASH, JSON.writeValueAsBytes(root), NOW);
            assertTrue(result.accepted().isEmpty());
            assertEquals(Map.of("CONFLICTING_ID", 1, "UNLISTED", 1), result.rejected());
        }
        var invalid = parse(GREEN, green(greenRow("example", 1, "N/A", NOW),
                greenRow("example", 2, "工程师 123-456-7890", NOW)), NOW);
        assertEquals(Map.of("METADATA", 2), invalid.rejected());
    }

    @Test
    void incompleteMalformedAndOversizedSnapshotsFailClosed() {
        for (String body : new String[]{"", "{}", "{\"jobs\":[]}", "{\"jobs\":[],\"meta\":{\"total\":1}}",
                "{\"jobs\":[],\"meta\":{\"total\":0},\"next\":\"url\"}",
                "{\"jobs\":[],\"jobs\":[],\"meta\":{\"total\":0}}",
                "{\"jobs\":[],\"meta\":{\"total\":0}} {}", "{\"jobs\":[],\"meta\":{\"total\":0},\"errors\":[]}"}) {
            assertThrows(IOException.class, () -> parse(GREEN, body.getBytes(UTF_8), NOW));
        }
        assertThrows(IOException.class, () -> parse(ASH, green(), NOW));
        assertThrows(IOException.class, () -> parse(GREEN, new byte[MAX_BYTES + 1], NOW));
    }

    @Test
    void completenessMarkersHaveTheSameMeaningAtRootAndInMetadata() throws Exception {
        for (var board : new Board[]{GREEN, ASH}) {
            for (boolean inMeta : new boolean[]{false, true}) {
                for (String flag : new String[]{"hasMore", "partial"}) {
                    for (String value : new String[]{"true", "null", "\"false\"", "\"unknown\"", "0", "1", "{}", "[]"}) {
                        var page = terminalPage(board);
                        var layer = inMeta ? page.withObjectProperty("meta") : page;
                        layer.set(flag, JSON.readTree(value));
                        assertThrows(IOException.class, () -> parse(board, JSON.writeValueAsBytes(page), NOW),
                                board.provider() + "/" + inMeta + "/" + flag + "=" + value);
                    }
                }
                for (String cursor : new String[]{"next", "nextPage", "nextCursor", "continuationToken"}) {
                    var page = terminalPage(board);
                    var layer = inMeta ? page.withObjectProperty("meta") : page;
                    layer.put(cursor, "fixture-page-two");
                    assertThrows(IOException.class, () -> parse(board, JSON.writeValueAsBytes(page), NOW));
                    layer.putNull(cursor);
                    layer.put("partial", false).put("hasMore", false);
                    assertEquals(0, parse(board, JSON.writeValueAsBytes(page), NOW).received());
                }
            }
        }
    }

    @Test
    void malformedMetadataAndContradictoryStatusCannotSupersedeACompleteSnapshot() throws Exception {
        var a = terminalPage(ASH);
        for (String shape : new String[]{"null", "false", "0", "\"metadata\"", "[]"}) {
            a.set("meta", JSON.readTree(shape));
            assertThrows(IOException.class, () -> parse(ASH, JSON.writeValueAsBytes(a), NOW));
        }
        var g = (ObjectNode) JSON.readTree(
                green(greenRow("example", 3, "开发岗位", NOW)));
        g.put("partial", false);
        g.withObjectProperty("meta").put("partial", true);
        assertThrows(IOException.class, () -> parse(GREEN, JSON.writeValueAsBytes(g), NOW));
        g.withObjectProperty("meta").put("partial", false);
        assertEquals("3", parse(GREEN, JSON.writeValueAsBytes(g), NOW).accepted().getFirst().externalId());
        g.withObjectProperty("meta").putArray("errors");
        assertThrows(IOException.class, () -> parse(GREEN, JSON.writeValueAsBytes(g), NOW));
    }

    @Test
    void workerRecordsFormatFailureWithoutStartingACandidateTransaction() throws Exception {
        var c = mock(Connection.class);
        var reservation = mock(PreparedStatement.class);
        var failed = mock(PreparedStatement.class);
        var ids = mock(ResultSet.class);
        when(c.getAutoCommit()).thenReturn(true);
        when(c.prepareStatement(startsWith("INSERT INTO intake_run"),
                eq(Statement.RETURN_GENERATED_KEYS))).thenReturn(reservation);
        when(reservation.executeUpdate()).thenReturn(1);
        when(reservation.getGeneratedKeys()).thenReturn(ids);
        when(ids.next()).thenReturn(true);
        when(ids.getLong(1)).thenReturn(77L);
        when(c.prepareStatement(startsWith(
                "UPDATE intake_run SET status='FAILED'"))).thenReturn(failed);
        var grant = new IntakeWorker.Grant(ASH, "SYNTH-25", LocalDate.of(2026, 12, 31));
        var page = terminalPage(ASH);
        page.withObjectProperty("meta").put("hasMore", true);
        var receipt = IntakeWorker.sync(c, grant, ignored -> JSON.writeValueAsBytes(page));
        assertEquals("FAILED_FORMAT", receipt.status());
        assertEquals(77L, receipt.runId());
        assertNull(receipt.accepted());
        verify(failed).setString(1, "FORMAT");
        verify(failed).setLong(2, 77L);
        verify(failed).executeUpdate();
        verify(c, never()).setAutoCommit(false);
        verify(c, never()).commit();
    }

    private static ObjectNode terminalPage(Board board) {
        var root = JSON.createObjectNode();
        root.putArray("jobs");
        if (board.provider() == Provider.GREENHOUSE) root.putObject("meta").put("total", 0);
        else root.put("apiVersion", "1");
        return root;
    }

    @Test
    void explicitManifestDisallowsUncontrolledDestinationsAndDuplicateBoards() throws IOException {
        String grant = """
                {"provider":"ASHBY","board":"example","employer":"示例企业",
                 "approvalRef":"SOURCE-123","approvedThrough":"%s"}
                """.formatted(LocalDate.now(ZoneOffset.UTC).plusDays(2)).strip();
        assertEquals(1, IntakeMain.grants(("[" + grant + "]").getBytes(UTF_8)).size());
        for (String invalid : new String[]{"[]", "[" + grant + "," + grant + "]",
                "[" + grant.replace("example", "../test") + "]",
                "[" + grant.replace("approvalRef", "url") + "]",
                "[" + grant.replace("ASHBY", "CRAWL") + "]"}) {
            assertThrows(IllegalArgumentException.class, () -> IntakeMain.grants(invalid.getBytes(UTF_8)));
        }
    }

    @Test
    void offlineEntrypointRequiresNoCredentialsAndSyncDefaultsOff(@TempDir Path path) throws IOException {
        Path source = Files.write(path.resolve("feed.json"), green(greenRow("example", 1, "测试岗位", Instant.now())));
        assertEquals(0, IntakeMain.run(new String[]{"--preview","GREENHOUSE","example","示例企业",source.toString()}, Map.of()));
        assertEquals(2, IntakeMain.run(new String[]{"--sync",source.toString()}, Map.of()));
        assertEquals(2, IntakeMain.run(new String[]{"--preview","GREENHOUSE","example","示例企业",path.toString()}, Map.of()));
    }

    @Test
    void loopbackTransportDoesNotFollowRedirectsRetryOrAcceptPartialData() throws IOException {
        var api = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        URI host = URI.create("http://127.0.0.1:" + api.getAddress().getPort());
        var count = new AtomicInteger();
        api.createContext("/", exchange -> {
            try (exchange) {
                count.incrementAndGet();
                String path = exchange.getRequestURI().getPath();
                exchange.getResponseHeaders().add("Content-Type", path.equals("/bad") ? "text/html" : "application/json");
                if (path.equals("/302")) exchange.getResponseHeaders().add("Location", "/200");
                if (path.equals("/partial")) exchange.getResponseHeaders().add("Content-Range", "bytes 0-1/3");
                byte[] body = green();
                int status = path.equals("/302") ? 302 : path.equals("/429") ? 429 : 200;
                exchange.sendResponseHeaders(status, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        api.start();
        try {
            assertArrayEquals(green(), IntakeFeed.request(host.resolve("/200")));
            for (String path : new String[]{"/302","/429","/bad","/partial"}) {
                assertThrows(IOException.class, () -> IntakeFeed.request(host.resolve(path)));
            }
            assertEquals(5, count.get());
            assertThrows(IOException.class, () -> IntakeFeed.request(URI.create("http://example.invalid")));
        } finally {
            api.stop(0);
        }
    }
}
