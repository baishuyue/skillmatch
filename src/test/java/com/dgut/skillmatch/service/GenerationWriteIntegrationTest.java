package com.dgut.skillmatch.service;

import com.dgut.skillmatch.DbFixture;
import com.dgut.skillmatch.config.AppConfig;
import com.dgut.skillmatch.database.ConnectionManager;
import com.dgut.skillmatch.database.TransactionManager;
import com.dgut.skillmatch.exception.AuthenticationException;
import com.dgut.skillmatch.exception.AuthorizationException;
import com.dgut.skillmatch.exception.BusinessException;
import com.dgut.skillmatch.exception.DataAccessException;
import com.dgut.skillmatch.model.JobMajor;
import com.dgut.skillmatch.model.MatchResult;
import com.dgut.skillmatch.model.RecommendationRun;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.model.UserStatus;
import com.dgut.skillmatch.recommendation.RecommendationPolicy;
import com.dgut.skillmatch.recommendation.SkillEvidence;
import com.dgut.skillmatch.repository.AuditLogDao;
import com.dgut.skillmatch.repository.CareerPreferenceDao;
import com.dgut.skillmatch.repository.CertificateDao;
import com.dgut.skillmatch.repository.ExperienceDao;
import com.dgut.skillmatch.repository.JobCategoryDao;
import com.dgut.skillmatch.repository.JobDao;
import com.dgut.skillmatch.repository.JobMajorDao;
import com.dgut.skillmatch.repository.JobSkillDao;
import com.dgut.skillmatch.repository.MajorDao;
import com.dgut.skillmatch.repository.MatchResultDao;
import com.dgut.skillmatch.repository.ProjectDao;
import com.dgut.skillmatch.repository.RecommendationRunDao;
import com.dgut.skillmatch.repository.StudentDao;
import com.dgut.skillmatch.repository.StudentSkillDao;
import com.dgut.skillmatch.repository.UserDao;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** 仅用于本机一次性 InnoDB 测试库。通过已有 DAO 注入点排列事务，不靠等待时间判断先后。 */
class GenerationWriteIntegrationTest {
    private final String prefix = "t-write-" + UUID.randomUUID().toString().substring(0, 12);
    private final List<Session> created = new ArrayList<>();
    private ConnectionManager db;
    private Session student, advisor, admin;
    private long target;
    private RecommendationService service;
    private Runnable afterInputs = () -> {};
    private int inserts;
    private Connection writeConnection;
    private boolean inspectLocks, failResults, failAudit;

    @BeforeEach
    void arrange() {
        DbFixture.ensureReady();
        db = DbFixture.manager();
        student = create(Role.STUDENT);
        advisor = create(Role.ADVISOR);
        admin = create(Role.ADMIN);
        target = DbFixture.insertTestStudent(student.userId(), prefix, "合成档案", true);
        DbFixture.insertTestStudentSkill(target, 1, 3);
        service = build();
    }

    private Session create(Role role) {
        String name = prefix + created.size();
        var actor = new Session(DbFixture.insertTestUser(name, role, "合成账号"), name, role, "合成账号");
        created.add(actor);
        return actor;
    }

    @AfterEach
    void clearOnlyThisCase() {
        if (db == null) return;
        new TransactionManager(db).inTransaction(c -> {
            DbFixture.guard(c);
            if (target != 0) {
                execute(c, "DELETE FROM recommendation_runs WHERE student_id = ?", target);
                execute(c, "DELETE FROM students WHERE id = ?", target);
            }
            for (Session s : created) {
                execute(c, "DELETE FROM audit_logs WHERE user_id = ?", s.userId());
                execute(c, "DELETE FROM users WHERE id = ?", s.userId());
            }
            return null;
        });
    }

    @Test
    void advisorSharingRevokedAfterInitialCheck() {
        afterInputs = () -> DbFixture.setShareFlag(target, false);
        denied("AUTH-005", () -> service.generate(advisor, target));
    }

    @Test
    void disabledActorStopsBeforeFirstWrite() {
        afterInputs = () -> DbFixture.setUserStatusRaw(advisor.userId(), UserStatus.DISABLED);
        denied("AUTH-002", () -> service.generate(advisor, target));
    }

    @Test
    void roleChangeInvalidatesExistingSession() {
        afterInputs = () -> update("UPDATE users SET role = 'ADMIN' WHERE id = ?", advisor.userId());
        denied("AUTH-004", () -> service.generate(advisor, target));
    }

    @Test
    void caseOnlyAdminRenameAlsoBlocksExplicitEngine() {
        afterInputs = () -> update("UPDATE users SET username = UPPER(username) WHERE id = ?", admin.userId());
        denied("AUTH-004", () -> service.generate(admin, target, "2.1"));
    }

    @Test
    void profileReassignmentStopsStudentWrite() {
        var other = create(Role.STUDENT);
        afterInputs = () -> update("UPDATE students SET user_id = ? WHERE id = ?", other.userId(), target);
        denied("AUTH-005", () -> service.generate(student, target));
    }

    @Test
    void actorAndTargetAreLockedBeforeFirstInsertThenReleased() throws SQLException {
        inspectLocks = true;
        var result = service.generate(advisor, target);
        assertEquals(1, inserts);
        assertFalse(result.results().isEmpty());
        assertNull(result.algorithmVersion());
        assertCounts(1, result.results().size(), 1);
        probeLocks(false);
        DbFixture.setShareFlag(target, false);
        assertThrows(AuthorizationException.class, () -> service.generate(advisor, target));
        assertEquals(1, inserts);
        assertCounts(1, result.results().size(), 1);
    }

    @Test
    void failuresAfterBatchOrAuditRollBackAllWrites() throws SQLException {
        failResults = true;
        var problem = assertThrows(IllegalStateException.class, () -> service.generate(advisor, target));
        assertEquals("synthetic-after-results", problem.getMessage());
        assertCounts(0, 0, 0);
        probeLocks(false);
        failResults = false;
        failAudit = true;
        var sql = assertThrows(DataAccessException.class, () -> service.generate(advisor, target));
        assertEquals("DB-001", sql.getErrorCode());
        assertEquals("synthetic-after-audit", sql.getCause().getMessage());
        assertEquals(2, inserts);
        assertCounts(0, 0, 0);
        probeLocks(false);
    }

    @Test
    void policyChangeAffectsNextRunNotTheInFlightRankingOrEvidence() {
        assertEquals(RecommendationPolicy.E1, service.policyForAdmin(admin));
        var reference = service.generate(student, target);
        try {
            afterInputs = () -> service.savePolicy(admin, "2.1");
            var during = service.generate(student, target);
            assertEquals(reference.results(), during.results());
            assertFalse(during.results().isEmpty());
            assertTrue(during.results().stream().allMatch(d -> SkillEvidence.read(d).isPresent()));
            assertNull(during.algorithmVersion());
            var next = service.generate(student, target);
            assertNull(next.algorithmVersion());
            assertEquals("2.1", service.latestRun(admin, target).algorithmVersion());
            assertTrue(next.results().stream().noneMatch(d -> SkillEvidence.read(d).isPresent()));
            assertEquals(during.results(), service.getRunResults(student, during.runId()));
            assertCounts(3, reference.results().size() + during.results().size() + next.results().size(), 0);
        } finally {
            service.savePolicy(admin, "E1");
        }
    }

    private void denied(String code, Runnable call) {
        var error = assertThrows(BusinessException.class, call::run);
        assertEquals("AUTH-002".equals(code) ? AuthenticationException.class : AuthorizationException.class,
                error.getClass());
        assertEquals(code, error.getErrorCode());
        assertEquals(0, inserts);
        assertCounts(0, 0, 0);
    }

    private void assertCounts(int runs, int matches, int audits) {
        String byTarget = "WHERE student_id = " + target;
        assertEquals(runs, DbFixture.count("recommendation_runs", byTarget));
        assertEquals(matches, DbFixture.count("match_results", byTarget));
        assertEquals(audits, DbFixture.count("audit_logs",
                "WHERE action='RECOMMENDATION_GENERATE' AND entity_type='student' AND entity_id=" + target));
    }

    // 两个独立连接。NOWAIT 在真正插入前探测，避免把外键隐式加锁误认为权限守卫的锁。
    private void probeLocks(boolean held) throws SQLException {
        try (var other = db.getConnection()) {
            assertNotSame(writeConnection, other);
            DbFixture.guard(other);
            DbFixture.requireTls(other);
            other.setAutoCommit(false);
            try {
                lockedRow(other, "SELECT id FROM users WHERE id=? FOR UPDATE NOWAIT", student.userId(), false);
                lockedRow(other, "SELECT id FROM users WHERE id=? FOR UPDATE NOWAIT", advisor.userId(), held);
                lockedRow(other, "SELECT id FROM students WHERE id=? FOR UPDATE NOWAIT", target, held);
            } finally {
                other.rollback();
            }
        }
    }

    private static void lockedRow(Connection c, String sql, long id, boolean held) throws SQLException {
        try (var ps = c.prepareStatement(sql)) {
            ps.setLong(1, id);
            if (held) {
                assertEquals(3572, assertThrows(SQLException.class, ps::executeQuery).getErrorCode());
            } else {
                try (var rs = ps.executeQuery()) {
                    assertTrue(rs.next());
                    assertEquals(id, rs.getLong(1));
                }
            }
        }
    }

    private void update(String sql, long... ids) {
        db.withConn(c -> {
            DbFixture.guard(c);
            assertTrue(c.getAutoCommit());
            assertEquals(1, execute(c, sql, ids));
        });
    }

    private static int execute(Connection c, String sql, long... ids) throws SQLException {
        try (var ps = c.prepareStatement(sql)) {
            for (int i = 0; i < ids.length; i++) ps.setLong(i + 1, ids[i]);
            return ps.executeUpdate();
        }
    }

    private RecommendationService build() {
        var majors = new JobMajorDao(db) {
            @Override public List<JobMajor> listByJobIds(List<Long> ids) {
                var rows = super.listByJobIds(ids);
                Runnable checkpoint = afterInputs;
                afterInputs = () -> {};
                checkpoint.run();
                return rows;
            }
        };
        var runs = new RecommendationRunDao(db) {
            @Override public long insert(Connection c, RecommendationRun run) throws SQLException {
                inserts++;
                DbFixture.guard(c);
                DbFixture.requireTls(c);
                assertFalse(c.getAutoCommit());
                writeConnection = c;
                if (inspectLocks) probeLocks(true);
                return super.insert(c, run);
            }
        };
        var matches = new MatchResultDao(db) {
            @Override public void insertBatch(Connection c, List<MatchResult> rows) throws SQLException {
                assertSame(writeConnection, c);
                super.insertBatch(c, rows);
                if (failResults) throw new IllegalStateException("synthetic-after-results");
            }
        };
        var audit = new AuditLogDao(db) {
            @Override public void insert(Connection c, Long user, String action, String entity, Long id, String detail)
                    throws SQLException {
                if ("RECOMMENDATION_GENERATE".equals(action)) assertSame(writeConnection, c);
                super.insert(c, user, action, entity, id, detail);
                if (failAudit) throw new SQLException("synthetic-after-audit");
            }
        };
        return new RecommendationService(new AccessService(new UserDao(db), new StudentDao(db)),
                new TransactionManager(db), AppConfig.load(), new StudentDao(db), new MajorDao(db),
                new StudentSkillDao(db), new ProjectDao(db), new ExperienceDao(db), new CertificateDao(db),
                new CareerPreferenceDao(db), new JobDao(db), new JobSkillDao(db), majors, new JobCategoryDao(db),
                runs, matches, audit);
    }
}
