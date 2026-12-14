package com.dgut.skillmatch.server;

import com.dgut.skillmatch.catalog.CatalogClient;
import com.dgut.skillmatch.catalog.CatalogPage;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class CatalogServerTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    private static Map<String, String> settings() {
        return new HashMap<>(Map.of(
                "SKILLMATCH_CATALOG_DB_NAME", "skillmatch_demo",
                "SKILLMATCH_CATALOG_DB_USER", "skillmatch_catalog",
                "SKILLMATCH_CATALOG_DB_PASSWORD", "test-value-only"));
    }

    @Test
    void separateReadOnlyConfigurationDoesNotInheritDesktopCredentials() {
        assertThrows(IllegalArgumentException.class, () -> CatalogConfig.from(
                Map.of("SKILLMATCH_DB_PASSWORD", "test-value-only")));
        var config = CatalogConfig.from(settings());
        assertEquals(18081, config.port());
        assertEquals(3307, config.databasePort());
        assertFalse(config.toString().contains("test-value-only"));
        try (var pool = config.open()) {
            assertTrue(pool.isReadOnly());
            assertEquals(0, pool.getMinimumIdle());
            assertEquals(4, pool.getMaximumPoolSize());
            assertTrue(pool.getJdbcUrl().startsWith("jdbc:mysql://127.0.0.1:3307/skillmatch_demo?"));
            assertTrue(pool.getJdbcUrl().contains("sslMode=REQUIRED"));
        }
    }

    @Test
    void invalidOrAmbiguousSettingsAreRejected() {
        var invalid = Map.of(
                "BIND", "0.0.0.0", "DB_HOST", "example.invalid", "DB_URL", "jdbc:mysql://localhost/",
                "DB_NAME", "other", "DB_USER", "root", "DB_PASSWORD", " ", "PORT", "3307", "DB_PORT", "65536");
        invalid.forEach((key, value) -> {
            var env = settings();
            env.put("SKILLMATCH_CATALOG_" + key, value);
            assertThrows(IllegalArgumentException.class, () -> CatalogConfig.from(env), key);
        });
        for (String value : new String[]{"0", "80", "1023", "-1", "not-a-number"}) {
            var env = settings();
            env.put("SKILLMATCH_CATALOG_PORT", value);
            assertThrows(IllegalArgumentException.class, () -> CatalogConfig.from(env));
        }
    }

    @Test
    void unavailableDatabaseDoesNotPassReadinessOrExposeErrorDetails() throws Exception {
        var queries = new AtomicInteger();
        try (var api = unavailable(queries); var client = HttpClient.newHttpClient()) {
            var response = get(client, api, "/healthz", 200);
            assertEquals("UP", JSON.readTree(response.body()).get("status").textValue());
            assertEquals(0, queries.get());
            var ready = get(client, api, "/readyz", 503);
            var jobs = get(client, api, "/v1/jobs", 503);
            assertEquals(Map.of("error", "CATALOG_UNAVAILABLE"), JSON.readValue(ready.body(), Map.class));
            assertEquals(ready.body(), jobs.body());
            assertNotEquals(ready.headers().firstValue("X-Request-Id"), jobs.headers().firstValue("X-Request-Id"));
            var gateway = new CatalogClient(api.port());
            assertThrows(IOException.class, () -> gateway.page(new CatalogPage.Window(0, 7)));
            assertEquals(3, queries.get());
        }
    }

    @Test
    void invalidRequestsNeverCallDatabase() throws Exception {
        var queries = new AtomicInteger();
        try (var api = unavailable(queries); var client = HttpClient.newHttpClient()) {
            for (String query : new String[]{"limit=0", "limit=51", "limit=x", "limit=2&limit=2",
                    "after=-1", "after=9999999999999999999", "after=7&after=5", "unknown=1", "limit=1&"}) {
                get(client, api, "/v1/jobs?" + query, 400);
            }
            get(client, api, "/readyz?limit=1", 400);
            get(client, api, "/v1/jobs/1", 404);
            var request = request(api, "/v1/jobs").POST(HttpRequest.BodyPublishers.noBody()).build();
            var response = client.send(request, HttpResponse.BodyHandlers.ofString());
            assertEquals(405, response.statusCode());
            assertEquals("GET", response.headers().firstValue("Allow").orElseThrow());
            assertEquals(0, queries.get());
        }
    }

    private static CatalogServer unavailable(AtomicInteger queries) throws IOException {
        return new CatalogServer(0, new CatalogRepository(() -> {
            queries.incrementAndGet();
            throw new SQLException("connection details are not public");
        }));
    }

    private static HttpRequest.Builder request(CatalogServer server, String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + path))
                .version(HttpClient.Version.HTTP_1_1).timeout(Duration.ofSeconds(8));
    }

    static HttpResponse<String> get(HttpClient client, CatalogServer server, String path, int code) throws Exception {
        var response = client.send(request(server, path).GET().build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(code, response.statusCode(), path);
        assertEquals("no-store", response.headers().firstValue("Cache-Control").orElseThrow());
        assertEquals("application/json; charset=utf-8", response.headers().firstValue("Content-Type").orElseThrow());
        UUID.fromString(response.headers().firstValue("X-Request-Id").orElseThrow());
        return response;
    }
}
