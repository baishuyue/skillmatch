package com.dgut.skillmatch.intake;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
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
