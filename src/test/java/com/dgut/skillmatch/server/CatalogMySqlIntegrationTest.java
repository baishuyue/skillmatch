package com.dgut.skillmatch.server;

import com.dgut.skillmatch.DbFixture;
import com.dgut.skillmatch.EnvLoader;
import com.dgut.skillmatch.catalog.CatalogClient;
import com.dgut.skillmatch.catalog.CatalogPage;
import com.dgut.skillmatch.util.SqlScriptRunner;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.*;

import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.*;

import static com.dgut.skillmatch.server.CatalogServerTest.get;
import static org.junit.jupiter.api.Assertions.*;

/** Real HTTP + MySQL. Disposable schema and two unique TLS-only accounts; no app schema migration. */
class CatalogMySqlIntegrationTest {
    private static final String SUFFIX = UUID.randomUUID().toString().substring(0, 8);
    private static final String DB = "skillmatch_test_cat_" + SUFFIX;
    private static final String OWNER = "sm_owner_" + SUFFIX;
    private static final String READER = "skillmatch_catalog_" + SUFFIX;
    private static final String HOST = "jdbc:mysql://127.0.0.1:3307/";
    private static final String TLS = "?sslMode=REQUIRED&characterEncoding=UTF-8";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static Connection admin;
    private static HikariDataSource pool;
    private static boolean createdDatabase, createdOwner, createdReader;
    private static String ownerAccount, readerAccount;

    @BeforeAll
    static void setup() throws Exception {
        DbFixture.ensureReady();
        admin = DriverManager.getConnection(HOST + TLS, "root", EnvLoader.rootPassword());
        // No IF NOT EXISTS: never reuse or clean up someone else's database/accounts.
        sql("CREATE DATABASE " + DB + " DEFAULT CHARACTER SET utf8mb4");
        createdDatabase = true;
        admin.setCatalog(DB);
        assertEquals(DB, admin.getCatalog());
        sql("CREATE TABLE jobs LIKE " + DbFixture.TEST_DB + ".jobs");
        sql(Files.readString(Path.of("db/catalog-release.sql")));

        // A Docker bridge and a native MySQL instance see different loopback peers.
        // Bind both disposable accounts to that exact host, never a '%' wildcard.
        try (var st = admin.createStatement(); var rs = st.executeQuery("SELECT SUBSTRING_INDEX(USER(), '@', -1)")) {
            assertTrue(rs.next());
            String peer = rs.getString(1);
            assertTrue(peer.matches("[a-zA-Z0-9.:-]{1,255}"));
            ownerAccount = "'" + OWNER + "'@'" + peer + "'";
            readerAccount = "'" + READER + "'@'" + peer + "'";
        }
        String ownerPassword = UUID.randomUUID() + "aQ8!";
        String readerPassword = UUID.randomUUID() + "aQ8!";
        sql("CREATE USER " + ownerAccount + " IDENTIFIED BY '" + ownerPassword + "' REQUIRE SSL");
        createdOwner = true;
        sql("CREATE USER " + readerAccount + " IDENTIFIED BY '" + readerPassword + "' REQUIRE SSL");
        createdReader = true;
        String scope = "`" + DB.replace("_", "\\_") + "`.*";
        sql("GRANT CREATE VIEW ON " + scope + " TO " + ownerAccount);
        for (var table : List.of("jobs", "catalog_versions_v1", "catalog_source_rights_v1", "catalog_job_releases_v1")) {
            sql("GRANT SELECT ON " + DB + "." + table + " TO " + ownerAccount);
        }
        try (var connection = DriverManager.getConnection(HOST + DB + TLS, OWNER, ownerPassword)) {
            SqlScriptRunner.run(connection, Files.readString(Path.of("db/catalog-public.sql")));
        }
        sql("REVOKE CREATE VIEW ON " + scope + " FROM " + ownerAccount);
        sql("ALTER USER " + ownerAccount + " ACCOUNT LOCK");
        sql("GRANT SELECT ON " + DB + ".catalog_public_jobs_v1 TO " + readerAccount);
        pool = new CatalogConfig(18081, 3307, DB, READER, readerPassword).open();
    }

    @AfterAll
    static void close() throws SQLException {
        if (pool != null) pool.close();
        if (admin == null) return;
        try (var connection = admin; var st = connection.createStatement()) {
            assertTrue(DB.matches("skillmatch_test_cat_[0-9a-f]{8}"));
            if (createdDatabase) st.execute("DROP DATABASE " + DB);
            if (createdReader) st.execute("DROP USER " + readerAccount);
            if (createdOwner) st.execute("DROP USER " + ownerAccount);
        }
    }

    private static void sql(String query) throws SQLException {
        SqlScriptRunner.run(admin, query);
    }

    private static CatalogServer start() throws Exception {
        return new CatalogServer(0, new CatalogRepository(pool::getConnection), true);
    }

    @BeforeEach
    void reset() throws SQLException {
        assertEquals(DB, admin.getCatalog());
        sql("""
            DELETE FROM jobs;
            DELETE FROM catalog_source_rights_v1;
            SET @now = UTC_TIMESTAMP(6);
            SET @grant_id = UUID_TO_BIN(UUID());
            INSERT INTO catalog_source_rights_v1
              (source_key, grant_version, rights_ref, state, allow_public, valid_from_utc, rights_until_utc)
            VALUES ('verified', @grant_id, 'fixture-rights', 'ACTIVE', 1,
                    @now - INTERVAL 2 DAY, @now + INTERVAL 1 DAY);
            """);
    }

    private static void jobs(int count) throws SQLException {
        try (var st = admin.prepareStatement("""
                INSERT INTO jobs (id, title, category_id, company_name, city, education_requirement,
                                  description, status, source, published_at)
                VALUES (?, ?, 1, '模拟企业', '广州', 'ANY', '可验证的岗位内容', 'PUBLISHED',
                        'verified', @now - INTERVAL 1 DAY + INTERVAL 8 HOUR)
                """)) {
            for (int id = 1; id <= count; id++) {
                st.setInt(1, id);
                st.setString(2, "岗位-" + id);
                st.addBatch();
            }
            st.executeBatch();
        }
    }

    private static void approve() throws SQLException {
        sql("""
            INSERT INTO catalog_job_releases_v1
              (job_id, source_key, grant_version, content_sha256, review_ref, state,
               verified_at_utc, approved_at_utc, fresh_until_utc)
            SELECT id, COALESCE(source_key, 'verified'), @grant_id, content_sha256,
                   'fixture-review', 'APPROVED', @now - INTERVAL 1 HOUR, @now, @now + INTERVAL 1 DAY
            FROM catalog_versions_v1;
            """);
    }

    private static List<Long> ids(CatalogClient client) throws Exception {
        return client.page(new CatalogPage.Window(0, 50)).items().stream().map(CatalogPage.Item::id).toList();
    }

    @Test
    void grantsAreRequiredEvenForPublishedRowsAndOnlyTheSixPublicFieldsAreReadable() throws Exception {
        jobs(3);
        try (var api = start(); var http = HttpClient.newHttpClient(); var c = pool.getConnection();
             var statement = c.createStatement()) {
            for (var table : List.of("jobs", "catalog_versions_v1", "catalog_job_releases_v1", "catalog_source_rights_v1")) {
                assertThrows(SQLException.class, () -> statement.executeQuery("SELECT * FROM " + table));
            }
            assertEquals("READY", JSON.readTree(get(http, api, "/readyz", 200).body()).get("status").textValue());
            var client = new CatalogClient(api.port());
            assertEquals(List.of(), ids(client));
            approve();
            var page = JSON.readTree(get(http, api, "/v1/jobs?limit=1", 200).body());
            assertEquals(2, page.size());
            assertEquals(1, page.get("items").size());
            var item = page.get("items").get(0);
            assertEquals(Set.of("id", "title", "companyName", "city", "employmentType", "workMode"),
                    item.properties().stream().map(Map.Entry::getKey).collect(java.util.stream.Collectors.toSet()));
            assertEquals(1, page.get("nextAfter").longValue());
            assertEquals("岗位-1", item.get("title").textValue());
        }
    }

    @Test
    void webPageUsesTheSameReleasedRowsAndRechecksOnEveryRead() throws Exception {
        jobs(4);
        sql("""
            UPDATE jobs SET id = 9007199254740993 WHERE id = 3;
            UPDATE jobs SET id = 9007199254740994 WHERE id = 4;
            """);
        try (var api = start(); var http = HttpClient.newHttpClient()) {
            var empty = JSON.readTree(get(http, api, "/catalog/jobs", 200).body());
            assertTrue(empty.at("/items").isEmpty());
            assertTrue(empty.at("/nextAfter").isNull());
            approve();
            sql("""
                UPDATE jobs SET title='复核后改动' WHERE id = 1;
                UPDATE catalog_job_releases_v1 SET revoked_at_utc=UTC_TIMESTAMP(6) WHERE job_id = 2;
                """);
            var page = JSON.readTree(get(http, api, "/catalog/jobs?after=0&limit=1", 200).body());
            assertEquals(1, page.at("/items").size());
            assertEquals("9007199254740993", page.at("/items/0/id").textValue());
            assertEquals("9007199254740993", page.at("/nextAfter").textValue());
            var path = "/catalog/jobs?after=9007199254740993&limit=1";
            var end = JSON.readTree(get(http, api, path, 200).body());
            assertEquals("9007199254740994", end.at("/items/0/id").textValue());
            assertTrue(end.at("/nextAfter").isNull());
            sql("UPDATE catalog_source_rights_v1 SET revoked_at_utc=UTC_TIMESTAMP(6)");
            assertEquals(empty, JSON.readTree(get(http, api, path, 200).body()));
            assertEquals(empty, JSON.readTree(get(http, api, "/catalog/jobs", 200).body()));
            assertTrue(ids(new CatalogClient(api.port())).isEmpty());
        }
    }

    @Test
    void missingAuthorizationDependencyFailsClosedEvenWithNoJobs() throws Exception {
        sql("RENAME TABLE catalog_source_rights_v1 TO suspended_rights");
        try (var api = start(); var http = HttpClient.newHttpClient()) {
            get(http, api, "/healthz", 200);
            for (var path : List.of("/readyz", "/v1/jobs", "/catalog/jobs")) {
                assertEquals(Map.of("error", "CATALOG_UNAVAILABLE"),
                        JSON.readValue(get(http, api, path, 503).body(), Map.class));
            }
        } finally {
            sql("RENAME TABLE suspended_rights TO catalog_source_rights_v1");
        }
    }

    @Test
    void seededUnknownUnpublishedAndFutureRowsAreRejectedEvenWithMatchingReview() throws Exception {
        jobs(11);
        sql("""
            UPDATE jobs SET source = CASE id
              WHEN 1 THEN 'SEED' WHEN 2 THEN 'seed' WHEN 3 THEN 'unknown' WHEN 4 THEN NULL
              WHEN 5 THEN '' WHEN 6 THEN 'unrecognized' WHEN 7 THEN 'Verified' ELSE source END;
            UPDATE jobs SET published_at = NULL WHERE id = 8;
            UPDATE jobs SET published_at = @now + INTERVAL 9 HOUR WHERE id = 9;
            UPDATE jobs SET status = 'ARCHIVED' WHERE id = 10;
            INSERT INTO catalog_source_rights_v1
              (source_key, grant_version, rights_ref, state, allow_public, valid_from_utc, rights_until_utc)
            SELECT source COLLATE utf8mb4_0900_bin, @grant_id, 'fixture', 'ACTIVE', 1,
                   @now - INTERVAL 2 DAY, @now + INTERVAL 1 DAY
            FROM jobs WHERE id IN (1, 2, 3, 5, 7);
            """);
        approve();
        try (var api = start()) {
            assertEquals(List.of(11L), ids(new CatalogClient(api.port())));
        }
    }

    @Test
    void changingAnyReviewedContentOrItsSourceImmediatelyInvalidatesTheGrant() throws Exception {
        jobs(7);
        approve();
        try (var api = start()) {
            var client = new CatalogClient(api.port());
            assertEquals(7, ids(client).size());
            sql("""
                UPDATE jobs SET title='另一岗位', updated_at=updated_at WHERE id=1;
                UPDATE jobs SET description='另一描述', updated_at=updated_at WHERE id=2;
                UPDATE jobs SET city='深圳', updated_at=updated_at WHERE id=3;
                UPDATE jobs SET source='Verified', updated_at=updated_at WHERE id=4;
                UPDATE jobs SET published_at=published_at - INTERVAL 1 HOUR, updated_at=updated_at WHERE id=5;
                UPDATE jobs SET status='ARCHIVED' WHERE id=6;
                """);
            assertEquals(List.of(7L), ids(client));
        }
    }

    @Test
    void rightsWithdrawalsAndVersionRotationAreImmediatelyVisibleWithoutFallback() throws Exception {
        jobs(1);
        approve();
        try (var api = start()) {
            var client = new CatalogClient(api.port());
            assertEquals(List.of(1L), ids(client));
            for (String change : List.of("state='PENDING'", "state='REVOKED'", "allow_public=0",
                    "rights_ref='  '", "revoked_at_utc=@now", "rights_until_utc=@now",
                    "valid_from_utc=@now + INTERVAL 1 HOUR", "grant_version=UUID_TO_BIN(UUID())")) {
                sql("UPDATE catalog_source_rights_v1 SET " + change);
                assertEquals(List.of(), ids(client), change);
                sql("""
                    UPDATE catalog_source_rights_v1 SET state='ACTIVE', allow_public=1,
                      rights_ref='fixture', revoked_at_utc=NULL, grant_version=@grant_id,
                      valid_from_utc=@now - INTERVAL 2 DAY, rights_until_utc=@now + INTERVAL 1 DAY;
                    """);
                assertEquals(List.of(1L), ids(client));
            }
            sql("UPDATE catalog_job_releases_v1 SET state='REVOKED'");
            assertThrows(SQLException.class, CatalogMySqlIntegrationTest::approve);
            assertEquals(List.of(), ids(client));
        }
    }

    @Test
    void onlyVerifiedApprovedCurrentReviewsWithEvidenceAndActiveDeadlinesAreReturned() throws Exception {
        jobs(9);
        approve();
        sql("""
            UPDATE catalog_job_releases_v1 SET approved_at_utc=NULL WHERE job_id=1;
            UPDATE catalog_job_releases_v1 SET state='PENDING' WHERE job_id=2;
            UPDATE catalog_job_releases_v1 SET verified_at_utc=@now + INTERVAL 1 HOUR WHERE job_id=3;
            UPDATE catalog_job_releases_v1 SET approved_at_utc=@now + INTERVAL 1 HOUR WHERE job_id=4;
            UPDATE catalog_job_releases_v1 SET fresh_until_utc=@now WHERE job_id=5;
            UPDATE catalog_job_releases_v1 SET revoked_at_utc=@now WHERE job_id=6;
            UPDATE catalog_job_releases_v1 SET review_ref=' ' WHERE job_id=7;
            UPDATE catalog_job_releases_v1 SET source_key='unverified' WHERE job_id=8;
            """);
        try (var api = start()) {
            assertEquals(List.of(9L), ids(new CatalogClient(api.port())));
        }
    }

    @Test
    void approvalsIncludeTheStartButExcludeBothDeadlinesAtExactDatabaseTime() throws Exception {
        jobs(3);
        approve();
        // Pin only the isolated fixture session, never the application clock or the server.
        sql("""
            SET time_zone='+00:00';
            SET @edge = @now + INTERVAL 1 HOUR;
            UPDATE catalog_job_releases_v1 SET approved_at_utc=@edge WHERE job_id=1;
            UPDATE catalog_job_releases_v1 SET fresh_until_utc=@edge WHERE job_id=2;
            UPDATE catalog_job_releases_v1 SET approved_at_utc=@edge + INTERVAL 1 SECOND WHERE job_id=3;
            SET timestamp=UNIX_TIMESTAMP(@edge);
            SET time_zone='-05:00';
            """);
        try (var st = admin.createStatement()) {
            try (var rs = st.executeQuery("SELECT id FROM catalog_public_jobs_v1")) {
                assertTrue(rs.next());
                assertEquals(1L, rs.getLong(1));
                assertFalse(rs.next());
            }
            sql("UPDATE catalog_source_rights_v1 SET rights_until_utc=@edge");
            try (var rs = st.executeQuery("SELECT id FROM catalog_public_jobs_v1")) {
                assertFalse(rs.next());
            }
        } finally {
            sql("SET timestamp=DEFAULT; SET time_zone=DEFAULT");
        }
    }

    @Test
    void filterBeforeKeysetFillsMaxPageAndDoesNotSkipOrDuplicateAfterWithdrawal() throws Exception {
        jobs(161);
        approve();
        sql("UPDATE catalog_job_releases_v1 SET state='PENDING' WHERE MOD(job_id, 3) <> 0");
        try (var api = start()) {
            var client = new CatalogClient(api.port());
            var page = client.page(new CatalogPage.Window(0, 50));
            assertEquals(50, page.items().size());
            assertEquals(150L, page.nextAfter());
            for (int i = 0; i < 50; i++) assertEquals(3L * (i + 1), page.items().get(i).id());
            sql("UPDATE catalog_job_releases_v1 SET state='REVOKED' WHERE job_id IN (3,153)");
            var end = client.page(new CatalogPage.Window(page.nextAfter(), 2));
            assertEquals(List.of(156L, 159L), end.items().stream().map(CatalogPage.Item::id).toList());
            assertNull(end.nextAfter());
            assertTrue(client.page(new CatalogPage.Window(159, 1)).items().isEmpty());
        }
    }
}
