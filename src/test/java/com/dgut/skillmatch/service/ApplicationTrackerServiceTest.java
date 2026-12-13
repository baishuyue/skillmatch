package com.dgut.skillmatch.service;

import com.dgut.skillmatch.DbFixture;
import com.dgut.skillmatch.database.SchemaInitializer;
import com.dgut.skillmatch.database.TransactionManager;
import com.dgut.skillmatch.exception.AuthenticationException;
import com.dgut.skillmatch.exception.AuthorizationException;
import com.dgut.skillmatch.exception.BusinessException;
import com.dgut.skillmatch.exception.ValidationException;
import com.dgut.skillmatch.model.ApplicationEvent;
import com.dgut.skillmatch.model.JobStatus;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.model.UserStatus;
import com.dgut.skillmatch.repository.ApplicationEventDao;
import com.dgut.skillmatch.repository.StudentDao;
import com.dgut.skillmatch.repository.UserDao;
import com.dgut.skillmatch.util.SqlScriptRunner;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Statement;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static com.dgut.skillmatch.model.ApplicationStage.*;
import static org.junit.jupiter.api.Assertions.*;

/** 真实 MySQL；每例使用独立 t- 学生。不改演示行、只清理自己创建的招聘岗位。 */
class ApplicationTrackerServiceTest {
    private ApplicationTrackerService service;
    private Session me;
    private long job;
    private long student;
    private final LocalDate today = ApplicationTrackerService.today();

    @BeforeEach
    void start() {
        DbFixture.ensureReady();
        DbFixture.wipeTestRows();
        StudentDao students = new StudentDao(DbFixture.manager());
        service = new ApplicationTrackerService(
                new AccessService(new UserDao(DbFixture.manager()), students),
                new TransactionManager(DbFixture.manager()), students,
                new ApplicationEventDao(DbFixture.manager()));
        me = account("t-atr-user", Role.STUDENT);
        student = DbFixture.insertTestStudent(me.userId(), "99102577001", "甲", true);
        job = DbFixture.queryLong("SELECT MIN(id) FROM jobs WHERE status='PUBLISHED'");
    }

    private Session account(String name, Role role) {
        return new Session(DbFixture.insertTestUser(name, role, name), name, role, name);
    }

    @AfterEach
    void clean() {
        DbFixture.wipeTestRows();
    }

    @Test
    void trackWithIndependentHistoryAndDelete() {
        assertTrue(service.board(me).isEmpty());
        assertTrue(service.save(me, job, 0, APPLIED, today, "  准备作品集  "));
        ApplicationEvent sent = service.board(me).getFirst();
        assertEquals("准备作品集", sent.note());
        assertEquals(today, sent.followUpOn());
        assertTrue(sent.due(today));
        assertEquals(1, service.dueCount(me));
        assertFalse(sent.due(today.minusDays(1)));
        assertTrue(sent.due(today.plusDays(1)));
        assertFalse(service.save(me, job, sent.id(), APPLIED, today, "准备作品集"));
        assertTrue(service.save(me, job, sent.id(), INTERVIEW, today.plusDays(1), "二面"));
        ApplicationEvent interview = service.board(me).getFirst();
        assertFalse(interview.due(today));
        assertEquals(0, service.dueCount(me));
        assertTrue(service.save(me, job, interview.id(), OFFER, today.plusDays(3), "确认入职日期"));
        assertTrue(service.save(me, job, service.board(me).getFirst().id(), ACCEPTED, null, "  "));
        List<ApplicationEvent> latest = service.board(me);
        assertEquals(1, latest.size());
        assertNull(latest.getFirst().note());
        assertTrue(latest.getFirst().stage().finished());
        assertFalse(latest.getFirst().due(today));
        assertEquals(List.of(ACCEPTED, OFFER, INTERVIEW, APPLIED), service.history(me, job)
                .stream().map(ApplicationEvent::stage).toList());
        assertEquals(0, DbFixture.count("job_interests", "WHERE student_id=" + student));
        service.remove(me, job, latest.getFirst().id());
        assertTrue(service.history(me, job).isEmpty());
        assertTrue(service.board(me).isEmpty());
    }

    @Test
    void eachStudentOwnsOneTimelinePerJob() {
        Session other = account("t-atr-other", Role.STUDENT);
        DbFixture.insertTestStudent(other.userId(), "99102577002", "乙", false);
        service.save(me, job, 0, OFFER, today, "面试城市");
        long myEvent = service.board(me).getFirst().id();
        assertTrue(service.board(other).isEmpty());
        assertTrue(service.history(other, job).isEmpty());
        assertEquals(0, service.dueCount(other));
        service.save(other, job, 0, PREPARING, null, null);
        assertThrows(BusinessException.class, () -> service.remove(other, job, myEvent));
        assertEquals(PREPARING, service.history(other, job).getFirst().stage());
        service.remove(me, job, myEvent);
        assertEquals(1, service.history(other, job).size());
    }

    @Test
    void noAdminOrAdvisorEvenWhenProfileIsShared() {
        assertThrows(AuthenticationException.class, () -> service.board(null));
        for (Role role : List.of(Role.ADVISOR, Role.ADMIN)) {
            Session staff = account("t-atr-" + role.name(), role);
            assertThrows(AuthorizationException.class, () -> service.board(staff));
            assertThrows(AuthorizationException.class, () -> service.dueCount(staff));
            assertThrows(AuthorizationException.class, () -> service.history(staff, job));
            assertThrows(AuthorizationException.class, () -> service.save(staff, job, 0, APPLIED, null, null));
            assertThrows(AuthorizationException.class, () -> service.remove(staff, job, 1));
        }
        DbFixture.setUserStatusRaw(me.userId(), UserStatus.DISABLED);
        assertThrows(AuthenticationException.class, () -> service.board(me));
    }

    @Test
    void validateDatesStagesNotesAndNewJob() {
        for (String status : List.of("DRAFT", "ARCHIVED")) {
            long unavailable = DbFixture.queryLong("SELECT MIN(id) FROM jobs WHERE status='" + status + "'");
            assertTrue(unavailable > 0);
            assertThrows(ValidationException.class, () -> service.save(me, unavailable, 0, APPLIED, null, null));
        }
        assertThrows(ValidationException.class, () -> service.save(me, job, 0, null, null, null));
        assertThrows(ValidationException.class, () -> service.save(me, job, 0, ENDED, today, null));
        assertThrows(ValidationException.class, () -> service.save(me, job, 0, OFFER, today.minusDays(1), null));
        assertThrows(ValidationException.class, () -> service.save(me, job, 0, OFFER, LocalDate.MAX, null));
        assertThrows(ValidationException.class, () -> service.save(me, job, 0, APPLIED, null, "字".repeat(241)));
        assertTrue(service.board(me).isEmpty());
        String text = "🌊".repeat(240);
        assertTrue(service.save(me, job, 0, APPLIED, null, text));
        assertEquals(text, service.board(me).getFirst().note());
    }

    @Test
    void latestPerJobSortedByDueThenUnscheduledThenFinished() {
        long second = DbFixture.queryLong("SELECT id FROM jobs WHERE status='PUBLISHED' ORDER BY id LIMIT 1,1");
        long third = DbFixture.queryLong("SELECT id FROM jobs WHERE status='PUBLISHED' ORDER BY id LIMIT 2,1");
        long fourth = DbFixture.queryLong("SELECT id FROM jobs WHERE status='PUBLISHED' ORDER BY id LIMIT 3,1");
        service.save(me, job, 0, INTERVIEW, today, null);
        service.save(me, second, 0, INTERVIEW, today.plusDays(2), null);
        service.save(me, third, 0, APPLIED, null, null);
        service.save(me, fourth, 0, ENDED, null, null);
        assertEquals(List.of(job, second, third, fourth),
                service.board(me).stream().map(ApplicationEvent::jobId).toList());
        service.save(me, job, service.board(me).getFirst().id(), ENDED, null, null);
        assertEquals(second, service.board(me).getFirst().jobId());
        assertEquals(4, service.board(me).size());
    }

    @Test
    void concurrentFirstSaveAndStaleUpdatesDoNotEraseNewerNotes() throws Exception {
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        Callable<Boolean> write = () -> {
            ready.countDown();
            assertTrue(go.await(8, TimeUnit.SECONDS));
            try {
                return service.save(me, job, 0, APPLIED, today, "初次投递");
            } catch (BusinessException conflict) {
                assertTrue(conflict.getMessage().contains("刷新"));
                return false;
            }
        };
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(write);
            var b = pool.submit(write);
            assertTrue(ready.await(8, TimeUnit.SECONDS));
            go.countDown();
            assertNotEquals(a.get(10, TimeUnit.SECONDS), b.get(10, TimeUnit.SECONDS));
        }
        long first = service.board(me).getFirst().id();
        service.save(me, job, first, INTERVIEW, today, "改为线上");
        assertThrows(BusinessException.class, () -> service.save(me, job, first, ENDED, null, null));
        assertThrows(BusinessException.class, () -> service.remove(me, job, first));
        assertEquals(2, service.history(me, job).size());
        assertEquals("改为线上", service.board(me).getFirst().note());
    }

    @Test
    void updateAfterArchivalAndIdempotentMigration() {
        long archived = DbFixture.manager().withConn(conn -> {
            DbFixture.guard(conn);
            try (Statement st = conn.createStatement()) {
                st.executeUpdate("""
                        INSERT INTO jobs (title,category_id,company_name,city,description,status,source)
                        SELECT '测试归档',MIN(id),'测试单位','东莞','测试','PUBLISHED','t-atr' FROM job_categories
                        """, Statement.RETURN_GENERATED_KEYS);
                try (var rs = st.getGeneratedKeys()) { rs.next(); return rs.getLong(1); }
            }
        });
        try {
            service.save(me, archived, 0, APPLIED, null, "跟进中");
            long first = service.board(me).getFirst().id();
            DbFixture.manager().withConn(conn -> {
                DbFixture.guard(conn);
                try (Statement st = conn.createStatement()) {
                    st.executeUpdate("UPDATE jobs SET status='ARCHIVED' WHERE id=" + archived + " AND source='t-atr'");
                }
                SqlScriptRunner.runResource(conn, "/sql/application_events.sql");
            });
            new SchemaInitializer(DbFixture.manager()).initialize();
            assertEquals(JobStatus.ARCHIVED, service.board(me).getFirst().jobStatus());
            assertTrue(service.save(me, archived, first, OFFER, today, null));
            assertEquals(2, service.history(me, archived).size());
            service.remove(me, archived, service.board(me).getFirst().id());
            assertThrows(ValidationException.class, () -> service.save(me, archived, 0, APPLIED, null, null));
        } finally {
            DbFixture.wipeTestRows();
            DbFixture.manager().withConn(conn -> {
                DbFixture.guard(conn);
                try (Statement st = conn.createStatement()) {
                    st.executeUpdate("DELETE FROM jobs WHERE id=" + archived + " AND source='t-atr'");
                }
            });
        }
    }
}
