package com.dgut.skillmatch.review;

import com.dgut.skillmatch.EnvLoader;
import com.dgut.skillmatch.config.DbConfig;
import com.dgut.skillmatch.database.ConnectionManager;
import com.dgut.skillmatch.database.TransactionManager;
import com.dgut.skillmatch.exception.BusinessException;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.repository.*;
import com.dgut.skillmatch.service.AccessService;
import com.dgut.skillmatch.service.JobService;
import com.dgut.skillmatch.service.Session;
import com.dgut.skillmatch.util.SqlScriptRunner;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** Fresh local test schema and per-test operator. No desktop credentials or outside feeds. */
class IntakeReviewIntegrationTest {
    private static final String HOST = "jdbc:mysql://127.0.0.1:3307/";
    private static final String OPTIONS = "?sslMode=REQUIRED&characterEncoding=UTF-8";
    private static final String CONFIRM = "REVIEWED_DRAFT_ONLY";

    @Test
    void operatorMustBeMappedActiveAndReviewExactEligibleSnapshot() throws Exception {
        trial((admin, operator, fixture) -> {
            assertThrows(SQLException.class, () -> operator.execute("SELECT * FROM jobs"));
            assertThrows(SQLException.class, () -> operator.execute("UPDATE jobs SET status='PUBLISHED'"));
            deny(operator, "CALL intake_review_list(0,10)", "INTAKE_REVIEW_DENIED");
            fixture.authorize(admin);
            String call = command(fixture.token);
            admin.execute("UPDATE users SET role='ADVISOR'");
            deny(operator, call, "INTAKE_REVIEW_DENIED");
            admin.execute("UPDATE users SET role='ADMIN', status='DISABLED'");
            deny(operator, call, "INTAKE_REVIEW_DENIED");
            admin.execute("UPDATE users SET status='ACTIVE'");
            admin.execute("UPDATE intake_operator SET enabled=FALSE");
            deny(operator, call, "INTAKE_REVIEW_DENIED");
            admin.execute("UPDATE intake_operator SET enabled=TRUE");
            assertEquals(fixture.token, value(operator, "CALL intake_review_list(0,10)", "review_token"));
            deny(operator, call.replace(CONFIRM, "NO"), "INTAKE_REVIEW_INCOMPLETE");
            deny(operator, call.replace("EV-QA-123", ""), "INTAKE_REVIEW_INCOMPLETE");
            deny(operator, call.replace("HYBRID", "UNKNOWN"), "INTAKE_REVIEW_INCOMPLETE");
            deny(operator, call.replace(fixture.token, "not-a-token"), "INTAKE_SNAPSHOT_NOT_ELIGIBLE");
            admin.execute("UPDATE skills SET status='DISABLED'");
            deny(operator, call, "INTAKE_DICTIONARY_INVALID");
            admin.execute("UPDATE skills SET status='ACTIVE'");
            admin.execute("UPDATE intake_run SET approved_through=UTC_DATE()-INTERVAL 1 DAY");
            deny(operator, call, "INTAKE_SNAPSHOT_NOT_ELIGIBLE");
            admin.execute("UPDATE intake_run SET approved_through=UTC_DATE(), accepted_count=2,received_count=2");
            deny(operator, call, "INTAKE_SNAPSHOT_NOT_ELIGIBLE");
            admin.execute("UPDATE intake_run SET accepted_count=1,received_count=1, fetched_at=UTC_TIMESTAMP()-INTERVAL 2 DAY");
            deny(operator, call, "INTAKE_SNAPSHOT_NOT_ELIGIBLE");
            assertCount(admin, "jobs", 0);
            assertCount(admin, "intake_draft_receipt", 0);
        });
    }

    @Test
    void withdrawalAndAuditFailureDoNotLeavePartialDrafts() throws Exception {
        trial((admin, operator, fixture) -> {
            fixture.authorize(admin);
            admin.execute("CREATE TRIGGER fixture_interrupt BEFORE INSERT ON audit_logs FOR EACH ROW "
                    + "SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'TEST_INTERRUPT'");
            deny(operator, command(fixture.token), "TEST_INTERRUPT");
            for (var table : List.of("jobs", "job_skills", "intake_draft_receipt", "audit_logs")) {
                assertCount(admin, table, 0);
            }
            admin.execute("DROP TRIGGER fixture_interrupt");
            admin.execute("INSERT INTO intake_run (source_key,business_day,fetched_at,employer,approval_ref,"
                    + "approved_through,status,payload_sha256,received_count,accepted_count) "
                    + "SELECT source_key,UTC_DATE(),UTC_TIMESTAMP(6),employer,approval_ref,approved_through,"
                    + "'READY',SHA2('withdrawn',256),0,0 FROM intake_run WHERE id=1");
            deny(operator, command(fixture.token), "INTAKE_SNAPSHOT_NOT_ELIGIBLE");
            assertCount(admin, "jobs", 0);
        });
    }

    @Test
    void concurrentReplayCommitsOnceAndSealsOnlyImportedDrafts() throws Exception {
        trial((admin, operator, fixture) -> {
            fixture.authorize(admin);
            String call = command(fixture.token);
            try (var second = fixture.connect(); var other = second.createStatement();
                 var pool = Executors.newFixedThreadPool(2)) {
                var gate = new CountDownLatch(1);
                var first = pool.submit(() -> { gate.await(); return value(operator, call, "replayed"); });
                var retry = pool.submit(() -> { gate.await(); return value(other, call, "replayed"); });
                gate.countDown();
                assertNotEquals(first.get(12, TimeUnit.SECONDS), retry.get(12, TimeUnit.SECONDS));
            }
            assertEquals("1", value(operator, call, "replayed"));
            deny(operator, call.replace("HYBRID","REMOTE"), "INTAKE_ALREADY_REVIEWED");
            for (var table : List.of("jobs", "job_skills", "intake_draft_receipt", "audit_logs")) {
                assertCount(admin, table, 1);
            }
            assertCount(admin, "jobs WHERE status='DRAFT' AND published_at IS NULL "
                    + "AND salary_min IS NULL AND salary_max IS NULL AND source='INTAKE:1'", 1);
            assertCount(admin, "intake_draft_receipt d JOIN intake_job j USING(run_id, external_id)"
                    + " WHERE d.source_url=j.source_url AND d.fetched_at<=d.reviewed_at AND d.admin_id=1"
                    + " AND evidence_ref='EV-QA-123' AND principal='" + fixture.reviewer + "'", 1);
            deny(admin, "UPDATE jobs SET status='PUBLISHED'", "INTAKE_DRAFT_SEALED");
            deny(admin, "UPDATE intake_draft_receipt SET source_url='changed'", "INTAKE_RECEIPT_IMMUTABLE");
            deny(admin, "DELETE FROM intake_draft_receipt", "INTAKE_RECEIPT_IMMUTABLE");
            assertThrows(SQLException.class, () -> admin.execute("DELETE FROM jobs WHERE id=1"));
            // The normal admin workflow must still work for unrelated, manually curated jobs.
            admin.execute("INSERT INTO jobs(title, category_id, company_name, city, education_requirement, description)"
                    + " VALUES ('curated',1,'example','test','ANY','test')");
            admin.execute("INSERT INTO job_skills(job_id, skill_id, importance, min_level) VALUES(2,1,'REQUIRED',3)");
            try (var cm = new ConnectionManager(new DbConfig(fixture.url(), "root", EnvLoader.rootPassword(), 2))) {
                var jobs = new JobDao(cm);
                var service = new JobService(new AccessService(new UserDao(cm), new StudentDao(cm)),
                        new TransactionManager(cm), jobs, new JobSkillDao(cm), new JobMajorDao(cm),
                        new JobCategoryDao(cm), new SkillDao(cm), new AuditLogDao(cm));
                var reviewer = new Session(1,"test", Role.ADMIN,"Test");
                assertEquals(2, service.listAllForAdmin(reviewer).size());
                assertTrue(jobs.listPublishedForMatching().isEmpty());
                assertTrue(assertThrows(BusinessException.class,
                        () -> service.publishJob(reviewer, 1)).getMessage().contains("封存"));
                assertThrows(BusinessException.class, () -> service.deleteJob(reviewer, 1));
                service.publishJob(reviewer, 2);
                assertEquals(List.of(2L), jobs.listPublishedForMatching().stream().map(j -> j.id()).toList());
            }
        });
    }

    private static String command(String token) {
        assertTrue(token.matches("[0-9a-f]{64}"));
        return "CALL intake_stage_draft(1,'10','" + token + "',1,'BACHELOR','FULL_TIME','HYBRID',1,3,"
                + "'Synthetic summary from the reviewer, not a real posting.','EV-QA-123','" + CONFIRM + "')";
    }

    private static void deny(Statement st, String sql, String code) {
        var error = assertThrows(SQLException.class, () -> st.execute(sql));
        assertEquals("45000", error.getSQLState(), error.getMessage());
        assertTrue(error.getMessage().contains(code), error.getMessage());
    }

    private static String value(Statement st, String sql, String column) throws SQLException {
        assertTrue(st.execute(sql));
        try (var rs = st.getResultSet()) {
            assertTrue(rs.next());
            return rs.getString(column);
        }
    }

    private static void assertCount(Statement st, String table, int expected) throws SQLException {
        assertEquals(String.valueOf(expected), value(st, "SELECT COUNT(*) AS n FROM " + table, "n"));
    }

    private static void install(Connection connection) throws Exception {
        // Do not run USE/DROP or create a default database from the base fixture.
        for (var sql : SqlScriptRunner.readStatements("/sql/schema.sql")) {
            if (sql.startsWith("CREATE TABLE ")) SqlScriptRunner.run(connection, sql);
        }
        SqlScriptRunner.runResource(connection, "/sql/intake-v1.sql");
        try (var in = Objects.requireNonNull(IntakeReviewIntegrationTest.class.getResourceAsStream(
                "/sql/intake-review-v1.sql")); var st = connection.createStatement()) {
            var script = new String(in.readAllBytes(), StandardCharsets.UTF_8).replace("\r", "");
            var ddl = script.split("DELIMITER \\$\\$\n", 2);
            SqlScriptRunner.run(connection, ddl[0]);
            for (var statement : ddl[1].split("\\$\\$\n")) {
                if (!statement.isBlank() && !statement.strip().equals("DELIMITER ;")) st.execute(statement);
            }
        }
    }

    private record Fixture(String url, String reviewer, String password, String token) {
        Connection connect() throws SQLException { return DriverManager.getConnection(url, reviewer, password); }
        void authorize(Statement st) throws SQLException {
            st.execute("INSERT INTO intake_operator(principal,admin_id) VALUES ('" + reviewer + "',1)");
        }
        @Override public String toString() { return "IsolatedReviewFixture"; }
    }

    @FunctionalInterface
    private interface Check { void run(Statement admin, Statement operator, Fixture fixture) throws Exception; }

    private static void trial(Check check) throws Exception {
        String id = UUID.randomUUID().toString().substring(0, 8);
        String db = "skillmatch_test_review_" + id;
        String name = "sm_review_" + id;
        String local = "'" + name + "'@'localhost'";
        try (var connection = DriverManager.getConnection(HOST + OPTIONS, "root", EnvLoader.rootPassword());
             var st = connection.createStatement()) {
            st.execute("CREATE DATABASE " + db + " DEFAULT CHARACTER SET utf8mb4");
            try {
                st.execute("USE " + db);
                assertEquals(db, value(st, "SELECT DATABASE() AS db", "db"));
                install(connection);
                st.execute("INSERT INTO users(username,password_hash,role,real_name) VALUES ('test','disabled','ADMIN','Test')");
                st.execute("INSERT INTO job_categories(name) VALUES ('Test')");
                st.execute("INSERT INTO skills(name) VALUES ('Java')");
                st.execute("""
                        INSERT INTO intake_run (source_key,business_day,fetched_at,employer,approval_ref,
                            approved_through,status,payload_sha256,received_count,accepted_count)
                        VALUES ('GREENHOUSE:reviewfixture',UTC_DATE()-INTERVAL 1 DAY,UTC_DATE()-INTERVAL 1 SECOND,
                            'Review Demo','TEST',UTC_DATE()+INTERVAL 1 DAY,'READY',SHA2('fixture',256),1,1)
                        """);
                st.execute("""
                        INSERT INTO intake_job(run_id,external_id,title,location,source_url,reported_at,fingerprint)
                        VALUES(1,'10','Mock engineer','Guangzhou','https://boards.greenhouse.io/reviewfixture/jobs/10',
                            UTC_DATE()-INTERVAL 2 DAY,SHA2('example',256))
                        """);
                st.execute("CREATE USER " + local + " IDENTIFIED BY RANDOM PASSWORD REQUIRE SSL");
                try {
                    String secret;
                    try (var password = st.getResultSet()) {
                        assertTrue(password.next());
                        secret = password.getString(3);
                    }
                    for (String entry : List.of("intake_review_list","intake_stage_draft")) {
                        st.execute("GRANT EXECUTE ON PROCEDURE " + db + "." + entry + " TO " + local);
                    }
                    var fixture = new Fixture(HOST + db + OPTIONS, name, secret,
                            value(st, "SELECT review_token FROM intake_review_candidates", "review_token"));
                    try (var app = fixture.connect(); var operator = app.createStatement()) {
                        check.run(st, operator, fixture);
                    }
                } finally {
                    st.execute("DROP USER " + local);
                }
            } finally {
                assertTrue(db.matches("skillmatch_test_review_[0-9a-f]{8}"));
                st.execute("DROP DATABASE " + db);
            }
        }
    }
}
