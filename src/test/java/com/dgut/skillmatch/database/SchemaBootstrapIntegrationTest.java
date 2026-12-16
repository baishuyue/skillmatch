package com.dgut.skillmatch.database;

import com.dgut.skillmatch.DbFixture;
import com.dgut.skillmatch.EnvLoader;
import com.dgut.skillmatch.config.DbConfig;
import com.dgut.skillmatch.exception.DataAccessException;
import com.dgut.skillmatch.util.SqlScriptRunner;
import org.junit.jupiter.api.Test;

import java.sql.DriverManager;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** 仅使用本机新建的独立随机测试库;不会重置应用库或复用既有测试表。 */
class SchemaBootstrapIntegrationTest {
    private static final String HOST = "jdbc:mysql://127.0.0.1:3307/";
    private static final String OPTIONS = DbFixture.TLS_OPTIONS + "&serverTimezone=Asia/Shanghai";

    @Test
    void existingDatabaseRequiresExplicitManagedMigrationAndPreservesPolicyOnDemoRestart() throws Exception {
        inNewTestDatabase(m -> {
            m.withConn(conn -> {
                for (String sql : SqlScriptRunner.readStatements("/sql/schema.sql")) {
                    if (sql.startsWith("CREATE TABLE ") && !sql.contains("recommendation_policy")) {
                        SqlScriptRunner.run(conn, sql);
                    }
                }
            });
            assertThrows(DataAccessException.class, () -> new SchemaInitializer(m, "managed").initialize());
            assertEquals(0, scalar(m, "SELECT COUNT(*) FROM information_schema.tables "
                    + "WHERE table_schema=DATABASE() AND table_name='recommendation_policy'"));
            new SchemaInitializer(m, "demo").initialize();
            assertEquals(0, scalar(m, "SELECT COUNT(*) FROM recommendation_policy"));
            m.withConn(conn -> {
                SqlScriptRunner.run(conn, "INSERT INTO recommendation_policy (id, policy_code) VALUES (1,'2.1')");
                SqlScriptRunner.runResource(conn, "/sql/recommendation-policy.sql");
            });
            new SchemaInitializer(m, "demo").initialize();
            assertEquals(1, scalar(m, "SELECT COUNT(*) FROM recommendation_policy WHERE id=1 AND policy_code='2.1'"));
        });
    }

    @Test
    void managedAndIncompleteDatabasesNeverTriggerReset() throws Exception {
        inNewTestDatabase(m -> {
            assertThrows(DataAccessException.class, () -> new SchemaInitializer(m, "managed").initialize());
            assertThrows(DataAccessException.class, () -> new SchemaInitializer(m, "unknown").initialize());
            assertEquals(0, scalar(m, "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE()"));
            m.withConn(conn -> {
                SqlScriptRunner.run(conn, "CREATE TABLE majors (id INT PRIMARY KEY);INSERT INTO majors VALUES(58)");
            });
            assertThrows(DataAccessException.class, () -> new SchemaInitializer(m, "demo").initialize());
            assertEquals(58, scalar(m, "SELECT id FROM majors"));
            assertEquals(1, scalar(m, "SELECT IS_FREE_LOCK(CONCAT('skillmatch:init:',MD5(DATABASE())))"));
        });
    }

    @Test
    void managedModeDoesNotCreateDemoAccountsAndConcurrentLaunchSeedsOnce() throws Exception {
        inNewTestDatabase(m -> {
            m.withConn(conn -> {
                for (String sql : SqlScriptRunner.readStatements("/sql/schema.sql")) {
                    if (sql.startsWith("CREATE TABLE ")) SqlScriptRunner.run(conn, sql);
                }
            });
            new SchemaInitializer(m, "managed").initialize();
            assertEquals(0, scalar(m, "SELECT COUNT(*) FROM users"));
            assertEquals(0, scalar(m, "SELECT COUNT(*) FROM jobs"));
            var gate = new CountDownLatch(1);
            try (var workers = Executors.newFixedThreadPool(2)) {
                Callable<Void> boot = () -> {
                    gate.await();
                    new SchemaInitializer(m, "demo").initialize();
                    return null;
                };
                var first = workers.submit(boot);
                var second = workers.submit(boot);
                gate.countDown();
                first.get(30, TimeUnit.SECONDS);
                second.get(30, TimeUnit.SECONDS);
            }
            assertEquals(6, scalar(m, "SELECT COUNT(*) FROM users"));
            assertEquals(4, scalar(m, "SELECT COUNT(*) FROM students"));
            assertEquals(1, scalar(m, "SELECT IS_FREE_LOCK(CONCAT('skillmatch:init:',MD5(DATABASE())))"));
        });
    }

    @Test
    void managedRefusesSeededJobsWithoutChangingDemoData() throws Exception {
        inNewTestDatabase(m -> {
            new SchemaInitializer(m, "demo").initialize();
            int before = scalar(m, "SELECT COUNT(*) FROM jobs WHERE source='SEED'");
            assertTrue(before > 0);
            var error = assertThrows(DataAccessException.class, () -> new SchemaInitializer(m, "managed").initialize());
            assertTrue(error.getMessage().contains("演示岗位（SEED）"));
            assertTrue(error.getMessage().contains("独立库"));
            new SchemaInitializer(m, "demo").initialize();
            assertEquals(before, scalar(m, "SELECT COUNT(*) FROM jobs WHERE source='SEED'"));
            assertEquals(6, scalar(m, "SELECT COUNT(*) FROM users"));
        });
    }

    @Test
    void inspectionOfAPartialSchemaReportsUnknownWithoutRepairingIt() throws Exception {
        inNewTestDatabase(m -> {
            m.withConn(conn -> {
                SqlScriptRunner.run(conn, """
                        CREATE TABLE users (id INT, username VARCHAR(20), role VARCHAR(20), status VARCHAR(20));
                        INSERT INTO users VALUES (1, 'fixture', 'ADMIN', 'ACTIVE');
                        CREATE TABLE match_results (id INT);
                        CREATE TABLE unrelated_fixture (id INT);
                        """);
            });
            var snapshot = new DatabaseInspector(m).inspect(1, "fixture").orElseThrow();
            assertFalse(snapshot.baselinePresent());
            assertFalse(snapshot.rankColumn());
            assertTrue(snapshot.missingTables().contains("jobs"));
            assertFalse(snapshot.missingTables().contains("match_results"));
            assertFalse(snapshot.toString().contains("unrelated_fixture"));
            assertTrue(snapshot.summary().isEmpty(), "不可用时不能显示为 0");
            assertEquals(3, scalar(m, "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE()"));
            assertEquals(1, scalar(m, "SELECT COUNT(*) FROM information_schema.columns"
                    + " WHERE table_schema=DATABASE() AND table_name='match_results'"));
        });
    }

    @Test
    void failureAfterWriteRollsBackEvenForErrors() throws Exception {
        inNewTestDatabase(m -> {
            m.withConn(conn -> {
                SqlScriptRunner.run(conn, "CREATE TABLE probe(id INT) ENGINE=InnoDB");
            });
            var problem = new AssertionError("模拟写入中断");
            var seen = assertThrows(AssertionError.class, () -> new TransactionManager(m).inTransaction(conn -> {
                SqlScriptRunner.run(conn, "INSERT INTO probe VALUES (1)");
                throw problem;
            }));
            assertSame(problem, seen);
            assertEquals(0, scalar(m, "SELECT COUNT(*) FROM probe"));
        });
    }

    static int scalar(ConnectionManager m, String sql) {
        return m.withConn(conn -> {
            try (var st = conn.createStatement(); var rs = st.executeQuery(sql)) {
                assertTrue(rs.next());
                return rs.getInt(1);
            }
        });
    }

    static void inNewTestDatabase(Check check) throws Exception {
        String name = "skillmatch_test_" + UUID.randomUUID().toString().substring(0, 8);
        String password = EnvLoader.rootPassword();
        try (var admin = DriverManager.getConnection(HOST + OPTIONS, "root", password);
             var st = admin.createStatement()) {
            DbFixture.requireTls(admin);
            // 不用 IF NOT EXISTS:若重名必须立即退出,不能清理不是本用例创建的库。
            st.execute("CREATE DATABASE " + name + " DEFAULT CHARACTER SET utf8mb4");
            try (var pool = new ConnectionManager(new DbConfig(HOST + name + OPTIONS, "root", password, 3))) {
                pool.withConn(DbFixture::requireTls);
                check.run(pool);
            } finally {
                assertTrue(name.matches("skillmatch_test_[0-9a-f]{8}"));
                st.execute("DROP DATABASE " + name);
            }
        }
    }

    interface Check {
        void run(ConnectionManager manager) throws Exception;
    }
}
