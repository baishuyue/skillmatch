package com.dgut.skillmatch.service;

import com.dgut.skillmatch.DbFixture;
import com.dgut.skillmatch.EnvLoader;
import com.dgut.skillmatch.config.DbConfig;
import com.dgut.skillmatch.database.ConnectionManager;
import com.dgut.skillmatch.exception.AuthenticationException;
import com.dgut.skillmatch.exception.AuthorizationException;
import com.dgut.skillmatch.exception.DataAccessException;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.model.UserStatus;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 只连接受守门保护的本地测试库，所有账号均为此类专用的合成记录。 */
class DatabaseMonitorIntegrationTest {
    private static DatabaseMonitorService monitor;
    private static Session admin;

    @BeforeAll
    static void fixture() {
        DbFixture.wipeTestRows();
        monitor = new DatabaseMonitorService(DbFixture.manager());
        admin = account("t-db-monitor-admin", Role.ADMIN);
    }

    @AfterAll
    static void clear() {
        DbFixture.wipeTestRows();
    }

    private static Session account(String name, Role role) {
        long id = DbFixture.insertTestUser(name, role, "合成巡检账号");
        return new Session(id, name, role, "合成巡检账号");
    }

    @Test
    void activeAdminGetsActualCountsAndNoIdentityOrServerDetails() {
        long users = DbFixture.count("users", null);
        long logs = DbFixture.count("audit_logs", null);
        var snapshot = monitor.inspect(admin, null);
        assertTrue(snapshot.version().matches("[0-9]+\\.[0-9]+\\.[0-9]+"));
        assertNotNull(snapshot.checkedAt());
        assertTrue(snapshot.baselinePresent());
        assertTrue(snapshot.requiredTables().contains("application_events"));
        assertEquals(DbFixture.count("jobs", "WHERE status='PUBLISHED'"),
                snapshot.summary().orElseThrow().publishedJobs());
        assertEquals(DbFixture.count("skills", "WHERE status='ACTIVE'"),
                snapshot.summary().orElseThrow().activeSkills());
        assertEquals(users, snapshot.summary().orElseThrow().accounts());
        assertEquals(users, DbFixture.count("users", null));
        assertEquals(logs, DbFixture.count("audit_logs", null));
        String text = snapshot.toString();
        for (String disallowed : new String[]{admin.username(), admin.realName(), "jdbc:", "127.0.0.1",
                DbFixture.TEST_DB, "password_hash"}) {
            assertFalse(text.contains(disallowed));
        }
    }

    @Test
    void rejectsUnauthenticatedStudentAdvisorAndStudentWorkspace() {
        assertThrows(AuthenticationException.class, () -> monitor.inspect(null, null));
        var student = account("t-db-monitor-student", Role.STUDENT);
        var teacher = account("t-db-monitor-advisor", Role.ADVISOR);
        assertThrows(AuthorizationException.class, () -> monitor.inspect(student, null));
        assertThrows(AuthorizationException.class, () -> monitor.inspect(teacher, null));
        assertThrows(AuthorizationException.class, () -> monitor.inspect(admin, 1L));
    }

    @Test
    void refreshRequiresSameIdentityAndCurrentStoredRoleAndStatus() {
        var account = account("t-db-monitor-rotated", Role.ADMIN);
        assertTrue(monitor.inspect(account, null).baselinePresent());
        DbFixture.setUserStatusRaw(account.userId(), UserStatus.DISABLED);
        assertThrows(AuthorizationException.class, () -> monitor.inspect(account, null));
        DbFixture.setUserStatusRaw(account.userId(), UserStatus.ACTIVE);
        DbFixture.manager().withConn(conn -> {
            DbFixture.guard(conn);
            try (var ps = conn.prepareStatement("UPDATE users SET role='ADVISOR' WHERE id=?")) {
                ps.setLong(1, account.userId());
                assertEquals(1, ps.executeUpdate());
            }
        });
        assertThrows(AuthorizationException.class, () -> monitor.inspect(account, null));
        var renamed = new Session(admin.userId(), "t-db-monitor-old-name", Role.ADMIN, null);
        assertThrows(AuthorizationException.class, () -> monitor.inspect(renamed, null));
    }

    @Test
    void readOnlyIsRestoredOnReturnAndOutageDoesNotExposeConnectionDetails() throws Exception {
        var single = new ConnectionManager(new DbConfig("jdbc:mysql://127.0.0.1:3307/" + DbFixture.TEST_DB
                + DbFixture.TLS_OPTIONS, EnvLoader.dbUser(), EnvLoader.dbPassword(), 1));
        var service = new DatabaseMonitorService(single);
        try (single) {
            assertTrue(service.inspect(admin, null).baselinePresent());
            try (var c = single.getConnection()) {
                DbFixture.requireTls(c);
                DbFixture.guard(c);
                assertFalse(c.isReadOnly());
                assertEquals(0, c.getNetworkTimeout());
            }
        }
        var error = assertThrows(DataAccessException.class, () -> service.inspect(admin, null));
        assertNull(error.getCause());
        assertFalse(error.getMessage().contains("jdbc:"));
        assertFalse(error.getMessage().contains("127.0.0.1"));
    }
}
