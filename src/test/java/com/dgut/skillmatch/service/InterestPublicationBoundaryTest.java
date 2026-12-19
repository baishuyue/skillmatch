package com.dgut.skillmatch.service;

import com.dgut.skillmatch.database.ConnectionManager;
import com.dgut.skillmatch.database.TransactionManager;
import com.dgut.skillmatch.exception.BusinessException;
import com.dgut.skillmatch.model.*;
import com.dgut.skillmatch.repository.*;
import java.sql.*;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Real student actions and transaction manager, scripted JDBC (no server / external application). */
class InterestPublicationBoundaryTest {
    private final long user=52, student=4294967313L, job=4294967324L;
    private final Session me=new Session(user,"local",Role.STUDENT,"甲");
    private final ConnectionManager db=mock(ConnectionManager.class);
    private final Connection c=mock(Connection.class);
    private final PreparedStatement lock=mock(PreparedStatement.class), count=mock(PreparedStatement.class);
    private final ResultSet jobRow=mock(ResultSet.class), countRow=mock(ResultSet.class);
    private final UserDao users=mock(UserDao.class);
    private final StudentDao students=mock(StudentDao.class);
    private final JobDao jobs=spy(new JobDao(db));
    private final JobInterestDao interests=spy(new JobInterestDao(db));
    private final JobInterestService service=new JobInterestService(new AccessService(users,students),
            new TransactionManager(db),jobs,interests,students);
    private int inserts;
    private String status="PUBLISHED";

    @BeforeEach void fixture() throws Exception {
        when(users.findById(user)).thenReturn(Optional.of(new User(user,"local",Role.STUDENT,"甲",null,null,UserStatus.ACTIVE)));
        when(students.findByUserId(user)).thenReturn(Optional.of(new Student(student,user,"A","甲",null,null,null,null,null,false)));
        // Classic timing window: the detached detail read still says PUBLISHED. The scripted
        // connection reports the authoritative row at transaction time, for this specific job.
        var prior = new Job(job,"合成",1,"合成","",null,null,null,null,null,null,null,null,null,JobStatus.PUBLISHED,null,null);
        doReturn(Optional.of(prior)).when(jobs).findById(job);
        doReturn(false).when(interests).existsActive(student,job,InterestType.FAVORITE);
        when(db.getConnection()).thenReturn(c);
        when(c.getAutoCommit()).thenReturn(true);
        when(c.prepareStatement("SELECT status FROM jobs WHERE id = ? FOR SHARE")).thenReturn(lock);
        when(lock.executeQuery()).thenReturn(jobRow);
        when(jobRow.next()).thenAnswer(inv -> status != null);
        when(jobRow.getString(1)).thenAnswer(inv -> status);
        when(c.prepareStatement(startsWith("SELECT COUNT(*) FROM job_interests"))).thenReturn(count);
        when(count.executeQuery()).thenReturn(countRow);
        when(countRow.next()).thenReturn(true);
        doAnswer(inv -> {inserts++; return null;}).when(interests).insertFavorite(c,student,job,null);
        doAnswer(inv -> {inserts++; return null;}).when(interests).insertIntention(c,student,job,"本人备注");
        doNothing().when(interests).deleteFavorite(c,student,job);
        doNothing().when(interests).withdrawIntention(c,student,job);
    }
    private void write(boolean favorite) {
        if(favorite) service.addFavorite(me,job); else service.submitIntention(me,job," 本人备注 ");
    }
    @ParameterizedTest
    @CsvSource({"true,ARCHIVED,BIZ-003","false,ARCHIVED,BIZ-003","true,DRAFT,BIZ-003","false,DRAFT,BIZ-003",
                "true,ABSENT,VAL-001","false,ABSENT,VAL-001"})
    void rejectsLatestNonPublishedOrMissing(boolean favorite,String atWrite,String code) throws Exception {
        status="ABSENT".equals(atWrite)?null:atWrite;
        BusinessException rejection=null;
        try {write(favorite);} catch(BusinessException ex){rejection=ex;}
        String actual=rejection==null?"ACCEPTED":rejection.getErrorCode();
        assertAll(()->assertEquals(code,actual),()->assertEquals(0,inserts,"unexpected writes recorded"),
                ()->verify(c).rollback(),()->verify(c,never()).commit());
    }
    @ParameterizedTest @CsvSource({"true","false"})
    void publishedWritesOnceAfterBoundReadOnSameTransaction(boolean favorite) throws Exception {
        write(favorite);
        assertEquals(1,inserts);
        var order=inOrder(c,lock,interests);
        order.verify(c).setAutoCommit(false);
        order.verify(lock).setLong(1,job);
        order.verify(lock).executeQuery();
        if(favorite) order.verify(interests).insertFavorite(c,student,job,null);
        else order.verify(interests).insertIntention(c,student,job,"本人备注");
        order.verify(c).commit();
        verify(db,times(1)).getConnection();
    }
    @Test void archivedDoesNotPreventRemovingOrWithdrawingExistingOwnRecord() throws Exception {
        status="ARCHIVED";
        service.removeFavorite(me,job); service.withdrawIntention(me,job);
        verify(interests).deleteFavorite(c,student,job);
        verify(interests).withdrawIntention(c,student,job);
        verifyNoInteractions(lock);
        verify(c,times(2)).commit();
    }
    @Test void nonStudentIsDeniedBeforeAnyTransaction() {
        Session other=new Session(53,"advisor",Role.ADVISOR,"乙");
        when(users.findById(53)).thenReturn(Optional.of(new User(53,"advisor",Role.ADVISOR,"乙",null,null,UserStatus.ACTIVE)));
        assertEquals("AUTH-004",assertThrows(BusinessException.class,()->service.addFavorite(other,job)).getErrorCode());
        assertEquals("AUTH-004",assertThrows(BusinessException.class,()->service.submitIntention(other,job,"")).getErrorCode());
        verifyNoInteractions(db);
    }
    @Test void duplicateActiveFavoriteStillReportsAlreadySaved() throws Exception {
        doReturn(true).when(interests).existsActive(student,job,InterestType.FAVORITE);
        when(countRow.getLong(1)).thenReturn(1L);
        assertEquals("BIZ-004",assertThrows(BusinessException.class,()->write(true)).getErrorCode());
        assertEquals(0,inserts);
    }
    @Test void errorReadingStatusDoesNotTryToWrite() throws Exception {
        when(lock.executeQuery()).thenThrow(new SQLException("synthetic disconnect"));
        assertThrows(com.dgut.skillmatch.exception.DataAccessException.class,()->write(false));
        assertEquals(0,inserts);
        verify(c).rollback(); verify(c,never()).commit();
    }
}
