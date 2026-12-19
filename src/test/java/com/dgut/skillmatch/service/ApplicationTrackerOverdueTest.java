package com.dgut.skillmatch.service;

import com.dgut.skillmatch.database.ConnectionManager;
import com.dgut.skillmatch.database.TransactionManager;
import com.dgut.skillmatch.exception.AuthorizationException;
import com.dgut.skillmatch.exception.BusinessException;
import com.dgut.skillmatch.exception.ValidationException;
import com.dgut.skillmatch.model.*;
import com.dgut.skillmatch.repository.ApplicationEventDao;
import com.dgut.skillmatch.repository.StudentDao;
import com.dgut.skillmatch.repository.UserDao;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.time.LocalDate;
import java.util.Optional;

import static com.dgut.skillmatch.model.ApplicationStage.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Editor save contract. Only JDBC and the persistence ports are synthetic. */
class ApplicationTrackerOverdueTest {
    private final long user = 31, student = 91, job = 77, version = 240;
    private final Session me = new Session(user, "student-a", Role.STUDENT, "甲");
    private final UserDao users = mock(UserDao.class);
    private final StudentDao students = mock(StudentDao.class);
    private final ApplicationEventDao events = mock(ApplicationEventDao.class);
    private final ConnectionManager db = mock(ConnectionManager.class);
    private final Connection c = mock(Connection.class);
    private final ApplicationTrackerService tracker = new ApplicationTrackerService(
            new AccessService(users, students), new TransactionManager(db), students, events);
    private final LocalDate today = ApplicationTrackerService.today();
    private final LocalDate overdue = today.minusDays(7);

    @BeforeEach void setup() throws Exception {
        when(users.findById(user)).thenReturn(Optional.of(
                new User(user,me.username(),me.role(),me.realName(),null,null,UserStatus.ACTIVE)));
        when(students.findByUserId(user)).thenReturn(Optional.of(
                new Student(student,user,"A",me.realName(),null,null,null,null,null,false)));
        when(db.getConnection()).thenReturn(c);
        when(c.getAutoCommit()).thenReturn(true);
        when(events.lockOwner(c,student,user)).thenReturn(true);
        when(events.published(c,job)).thenReturn(true);
    }

    private void existing(JobStatus status) throws Exception {
        when(events.latest(c,student,job)).thenReturn(Optional.of(new ApplicationEvent(version,job,
                "岗位","单位","东莞",status,APPLIED,overdue,"原备注",null)));
    }
    private boolean save(long expected, ApplicationStage stage, LocalDate when, String note) {
        return tracker.save(me,job,expected,stage,when,note);
    }
    private void noWrite() throws Exception {
        verify(events,never()).append(any(),anyLong(),anyLong(),any(),any(),any());
    }

    @Test void canEditNotesWithoutMovingOrClearingOriginalOverdueReminder() throws Exception {
        existing(JobStatus.PUBLISHED);
        assertTrue(save(version,APPLIED,overdue," 补充面试笔记 "));
        verify(events).append(c,student,job,APPLIED,overdue,"补充面试笔记");
        verify(c).commit();
    }

    @Test void exactRetryOfOverdueSnapshotDoesNotAppend() throws Exception {
        existing(JobStatus.PUBLISHED);
        assertFalse(save(version,APPLIED,overdue,"原备注"));
        noWrite();
    }

    @Test void archiveAllowsContinuingExistingActiveStageButNotNewHistory() throws Exception {
        when(events.published(c,job)).thenReturn(false);
        assertThrows(ValidationException.class,()->save(0,APPLIED,null,"第一条"));
        noWrite();
        existing(JobStatus.ARCHIVED);
        assertTrue(save(version,INTERVIEW,overdue,"准备面试"));
        verify(events).append(c,student,job,INTERVIEW,overdue,"准备面试");
    }

    @Test void cannotAddOrChangeReminderToAnotherPastDate() throws Exception {
        assertThrows(ValidationException.class,()->save(0,APPLIED,overdue,"新记录"));
        existing(JobStatus.PUBLISHED);
        assertThrows(ValidationException.class,()->save(version,APPLIED,overdue.plusDays(2),"改期"));
        assertThrows(ValidationException.class,()->save(version,APPLIED,overdue.minusDays(2),"改期"));
        noWrite();
    }

    @Test void canClearOrRescheduleDueDateButFinishedStageRequiresClear() throws Exception {
        existing(JobStatus.PUBLISHED);
        assertThrows(ValidationException.class,()->save(version,ENDED,overdue,"不用跟进"));
        assertThrows(ValidationException.class,()->save(version,ACCEPTED,overdue,"结束"));
        noWrite();
        assertTrue(save(version,APPLIED,null,"保留笔记"));
        assertTrue(save(version,APPLIED,today.plusDays(3),"改到下周"));
        assertTrue(save(version,ENDED,null,"结束"));
        verify(events).append(c,student,job,APPLIED,null,"保留笔记");
        verify(events).append(c,student,job,APPLIED,today.plusDays(3),"改到下周");
        verify(events).append(c,student,job,ENDED,null,"结束");
    }

    @Test void staleEditorCannotReuseAnOldReminder() throws Exception {
        existing(JobStatus.PUBLISHED);
        var error = assertThrows(BusinessException.class,()->save(version-1,APPLIED,overdue,"旧窗口"));
        assertEquals("BIZ-TRACK-STALE",error.getErrorCode());
        verify(c).rollback();
        noWrite();
    }

    @Test void changedOwnerCannotCarryForwardReminder() throws Exception {
        existing(JobStatus.PUBLISHED);
        when(events.lockOwner(c,student,user)).thenReturn(false);
        assertThrows(ValidationException.class,()->save(version,APPLIED,overdue,"其他人"));
        verify(events,never()).latest(any(),anyLong(),anyLong());
        verify(c).rollback();
        noWrite();
    }

    @Test void changedRoleCannotUseOldStudentSession() throws Exception {
        when(users.findById(user)).thenReturn(Optional.of(
                new User(user,me.username(),Role.ADVISOR,me.realName(),null,null,UserStatus.ACTIVE)));
        assertThrows(AuthorizationException.class,()->save(version,APPLIED,overdue,"旧账号"));
        verifyNoInteractions(events,db);
    }
}
