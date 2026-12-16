package com.dgut.skillmatch.server;

import com.dgut.skillmatch.catalog.CatalogPage;
import com.dgut.skillmatch.model.EmploymentType;
import com.dgut.skillmatch.model.WorkMode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static com.dgut.skillmatch.server.CatalogServerTest.get;
import static org.junit.jupiter.api.Assertions.*;

class CatalogBrowseTest {
    private static final String POLICY = "X-SkillMatch-Catalog-Policy";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String WEB = "/catalog/jobs?after=0&limit=20";

    @Test
    void browsingRequiresExplicitFlagAndDedicatedDatabase() {
        var env = new HashMap<>(Map.of("SKILLMATCH_CATALOG_DB_NAME", "skillmatch_pilot",
                "SKILLMATCH_CATALOG_DB_USER", "skillmatch_catalog",
                "SKILLMATCH_CATALOG_DB_PASSWORD", "fixture-only"));
        assertFalse(CatalogConfig.from(env).browseEnabled());
        var key = "SKILLMATCH_CATALOG_BROWSE_ENABLED";
        env.put(key, "false");
        assertFalse(CatalogConfig.from(env).browseEnabled());
        for (String flag : List.of("", "TRUE", "yes", "1", "true ")) {
            env.put(key, flag);
            assertThrows(IllegalArgumentException.class, () -> CatalogConfig.from(env));
        }
        env.put(key, "true");
        for (String db : List.of("skillmatch", "skillmatch_demo", "skillmatch_ui", "skillmatch_pilotx",
                "skillmatch_test_", "skillmatch_test__a", "skillmatch_test1")) {
            env.put("SKILLMATCH_CATALOG_DB_NAME", db);
            assertThrows(IllegalArgumentException.class, () -> CatalogConfig.from(env));
        }
        for (String db : List.of("skillmatch_test", "skillmatch_pilot", "skillmatch_test_cat_8ab")) {
            env.put("SKILLMATCH_CATALOG_DB_NAME", db);
            assertTrue(CatalogConfig.from(env).browseEnabled());
        }
    }

    @Test
    void defaultOffHidesResourcesAndJobsWithoutLookingAtTheDatabase() throws Exception {
        var calls = new AtomicInteger();
        try (var server = new CatalogServer(0, w -> {
            calls.incrementAndGet();
            return new CatalogPage(List.of(), null);
        }); var http = HttpClient.newHttpClient()) {
            for (String path : List.of("/catalog/", "/catalog/app.css", "/catalog/app.js", WEB, "/catalog/jobs")) {
                assertTrue(get(http, server, path, 404).headers().firstValue(POLICY).isEmpty());
            }
            assertEquals(0, calls.get());
            get(http, server, "/v1/jobs", 200);
            assertEquals(1, calls.get());
        }
    }

    private static HttpRequest.Builder request(CatalogServer server, String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + path))
                .version(HttpClient.Version.HTTP_1_1).timeout(Duration.ofSeconds(5));
    }

    @Test
    void fixedResourcesWorkWhileOfflineAndHaveNoDatabaseOrRemoteDependencies() throws Exception {
        var calls = new AtomicInteger();
        try (var server = new CatalogServer(0, w -> {
            calls.incrementAndGet();
            throw new SQLException("private-details");
        }, true); var http = HttpClient.newHttpClient()) {
            for (var entry : Map.of("/catalog/", "text/html", "/catalog/app.js", "text/javascript",
                    "/catalog/app.css", "text/css").entrySet()) {
                var res = http.send(request(server, entry.getKey()).GET().build(), HttpResponse.BodyHandlers.ofString());
                assertEquals(200, res.statusCode());
                assertFalse(res.body().isBlank());
                var headers = res.headers();
                assertEquals(entry.getValue() + "; charset=utf-8", headers.firstValue("Content-Type").orElseThrow());
                assertEquals("nosniff", headers.firstValue("X-Content-Type-Options").orElseThrow());
                assertEquals("no-referrer", headers.firstValue("Referrer-Policy").orElseThrow());
                assertEquals("no-store", headers.firstValue("Cache-Control").orElseThrow());
                assertEquals("same-origin", headers.firstValue("Cross-Origin-Resource-Policy").orElseThrow());
                assertEquals("default-src 'none'; script-src 'self'; style-src 'self'; "
                        + "connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'",
                        headers.firstValue("Content-Security-Policy").orElseThrow());
                assertTrue(headers.firstValue(POLICY).isEmpty());
                assertTrue(headers.firstValue("Access-Control-Allow-Origin").isEmpty());
                for (String absent : List.of("/v1/jobs", "SKILLMATCH_", "http://", "https://", "innerHTML",
                        "sessionStorage", "localStorage")) {
                    assertFalse(res.body().contains(absent), absent);
                }
            }
            assertEquals(0, calls.get());
            var res = get(http, server, WEB, 503);
            assertEquals("{\"error\":\"CATALOG_UNAVAILABLE\"}", res.body());
            assertTrue(res.headers().firstValue(POLICY).isEmpty());
            assertTrue(res.headers().firstValue("Retry-After").isEmpty());
            assertEquals(1, calls.get());
        }
    }

    @Test
    void routingAndLocalRequestGuardsPrecedeDatabaseAdmission() throws Exception {
        var calls = new AtomicInteger();
        try (var server = new CatalogServer(0, w -> {
            calls.incrementAndGet();
            return new CatalogPage(List.of(), null);
        }, true); var http = HttpClient.newHttpClient()) {
            for (String path : List.of("/catalog", "/catalog/index.html", "/catalog/app.js/", "/catalog/jobs/",
                    "/catalog/%6aobs", "/catalog/other?x=1", "/catalog/jobs/data")) {
                get(http, server, path, 404);
            }
            for (String query : List.of("after=01", "after=9223372036854775808", "limit=0", "limit=51",
                    "after=0&after=1", "limit=2&", "unknown=1", "after=" + "0".repeat(65))) {
                get(http, server, "/catalog/jobs?" + query, 400);
            }
            for (String path : List.of("/catalog/", "/catalog/app.js", "/catalog/app.css")) {
                get(http, server, path + "?x=1", 400);
            }
            for (String path : List.of("/catalog/", WEB, "/v1/jobs")) {
                var origin = request(server, path).header("Origin", "http://localhost:" + server.port()).GET().build();
                assertEquals(403, http.send(origin, HttpResponse.BodyHandlers.discarding()).statusCode());
                var post = request(server, path).POST(HttpRequest.BodyPublishers.noBody()).build();
                assertEquals(405, http.send(post, HttpResponse.BodyHandlers.discarding()).statusCode());
                var body = request(server, path).method("GET", HttpRequest.BodyPublishers.ofString("x")).build();
                assertEquals(400, http.send(body, HttpResponse.BodyHandlers.discarding()).statusCode());
                try (var socket = new Socket("127.0.0.1", server.port())) {
                    socket.setSoTimeout(3000);
                    socket.getOutputStream().write(("GET " + path + " HTTP/1.1\r\nHost: example.invalid\r\n"
                            + "Connection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                    var in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII));
                    assertTrue(in.readLine().startsWith("HTTP/1.1 403 "));
                }
            }
            assertEquals(0, calls.get());
        }
    }

    @Test
    void webDecimalsStayExactWithoutChangingNumericApiOrSharingItsPolicyMarker() throws Exception {
        long high = 9007199254740993L;
        try (var server = new CatalogServer(0, w -> {
            long id = w.after() == 0 ? high : Long.MAX_VALUE;
            return new CatalogPage(List.of(new CatalogPage.Item(id, "工程师", "合成公司", "东莞",
                    EmploymentType.INTERNSHIP, WorkMode.HYBRID)), w.after() == 0 ? high : null);
        }, true); var http = HttpClient.newHttpClient()) {
            var old = get(http, server, "/v1/jobs?limit=1", 200);
            var oldPage = JSON.readTree(old.body());
            assertTrue(old.headers().firstValue(POLICY).isEmpty());
            assertTrue(oldPage.at("/items/0/id").isNumber());
            assertEquals(high, oldPage.at("/nextAfter").longValue());
            var res = get(http, server, "/catalog/jobs?limit=1", 200);
            assertEquals("public-jobs-v1", res.headers().firstValue(POLICY).orElseThrow());
            assertEquals(JSON.readTree("""
                    {"items":[{"id":"9007199254740993","title":"工程师","companyName":"合成公司",
                    "city":"东莞","employmentType":"INTERNSHIP","workMode":"HYBRID"}],
                    "nextAfter":"9007199254740993"}
                    """), JSON.readTree(res.body()));
            var last = JSON.readTree(get(http, server, "/catalog/jobs?after=" + high, 200).body());
            assertEquals("9223372036854775807", last.at("/items/0/id").textValue());
            assertTrue(last.at("/nextAfter").isNull());
        }
    }
}
