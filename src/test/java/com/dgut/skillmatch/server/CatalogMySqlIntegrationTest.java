package com.dgut.skillmatch.server;

import com.dgut.skillmatch.DbFixture;
import com.dgut.skillmatch.catalog.CatalogClient;
import com.dgut.skillmatch.catalog.CatalogPage;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.net.http.HttpClient;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static com.dgut.skillmatch.server.CatalogServerTest.get;
import static org.junit.jupiter.api.Assertions.*;

/** 使用现有隔离测试库和真实 HTTP；读写夹具仍限定在 DbFixture 的受保护测试库内。 */
class CatalogMySqlIntegrationTest {
    @BeforeAll
    static void setup() {
        DbFixture.ensureReady();
    }

    private static CatalogServer start() throws Exception {
        return new CatalogServer(0, new CatalogRepository(DbFixture.manager()::getConnection));
    }

    @Test
    void actualHttpResponseOnlyContainsTheCatalogProjection() throws Exception {
        try (var api = start(); var http = HttpClient.newHttpClient()) {
            var json = new ObjectMapper();
            var ready = get(http, api, "/readyz", 200);
            assertEquals("READY", json.readTree(ready.body()).get("status").textValue());
            var page = json.readTree(get(http, api, "/v1/jobs?limit=1", 200).body());
            assertEquals(2, page.size());
            assertEquals(1, page.get("items").size());
            var item = page.get("items").get(0);
            assertEquals(Set.of("id", "title", "companyName", "city", "employmentType", "workMode"),
                    item.properties().stream().map(java.util.Map.Entry::getKey).collect(Collectors.toSet()));
            assertEquals(item.get("id").longValue(), page.get("nextAfter").longValue());
        }
    }

    @Test
    void loopbackClientReadsPublishedRowsExactlyOnceThroughFinalPage() throws Exception {
        List<Long> expected = DbFixture.manager().withConn(conn -> {
            DbFixture.guard(conn);
            var ids = new ArrayList<Long>();
            try (var st = conn.createStatement();
                 var rows = st.executeQuery("SELECT id FROM jobs WHERE status='PUBLISHED' ORDER BY id")) {
                while (rows.next()) ids.add(rows.getLong(1));
            }
            return ids;
        });
        assertTrue(expected.size() > 3);
        assertTrue(DbFixture.count("jobs", null) > expected.size());
        try (var api = start()) {
            var client = new CatalogClient(api.port());
            List<Long> observed = new ArrayList<>();
            Long cursor = 0L;
            while (cursor != null) {
                var page = client.page(new CatalogPage.Window(cursor, 3));
                observed.addAll(page.items().stream().map(CatalogPage.Item::id).toList());
                assertTrue(observed.size() <= expected.size());
                cursor = page.nextAfter();
            }
            assertEquals(expected, observed);
            var end = client.page(new CatalogPage.Window(expected.getLast(), 3));
            assertTrue(end.items().isEmpty());
            assertNull(end.nextAfter());
        }
    }

    @Test
    void publishedJobIsNoLongerReturnedAfterArchival() throws Exception {
        String title = "目录测试-" + UUID.randomUUID();
        long id = DbFixture.manager().withConn(c -> {
            DbFixture.guard(c);
            try (var st = c.prepareStatement("""
                    INSERT INTO jobs (title, category_id, company_name, city,
                                      education_requirement, description, status)
                    VALUES (?, (SELECT MIN(id) FROM job_categories), '示例公司', '广州',
                            'ANY', '仅用于测试', 'PUBLISHED')
                    """, Statement.RETURN_GENERATED_KEYS)) {
                st.setString(1, title);
                st.executeUpdate();
                try (var keys = st.getGeneratedKeys()) {
                    assertTrue(keys.next());
                    return keys.getLong(1);
                }
            }
        });
        try (var api = start()) {
            var client = new CatalogClient(api.port());
            var window = new CatalogPage.Window(id - 1, 1);
            assertEquals(title, client.page(window).items().getFirst().title());
            DbFixture.manager().withConn(c -> {
                DbFixture.guard(c);
                try (var st = c.prepareStatement("UPDATE jobs SET status='ARCHIVED' WHERE id=? AND title=?")) {
                    st.setLong(1, id);
                    st.setString(2, title);
                    assertEquals(1, st.executeUpdate());
                }
            });
            assertTrue(client.page(window).items().stream().noneMatch(item -> item.id() == id));
        } finally {
            DbFixture.manager().withConn(c -> {
                DbFixture.guard(c);
                try (var st = c.prepareStatement("DELETE FROM jobs WHERE id=? AND title=?")) {
                    st.setLong(1, id);
                    st.setString(2, title);
                    assertEquals(1, st.executeUpdate());
                }
            });
        }
    }
}
