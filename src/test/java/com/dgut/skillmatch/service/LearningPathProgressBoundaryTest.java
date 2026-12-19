package com.dgut.skillmatch.service;

import com.dgut.skillmatch.database.ConnectionManager;
import com.dgut.skillmatch.database.TransactionManager;
import com.dgut.skillmatch.exception.BusinessException;
import com.dgut.skillmatch.model.AccessLevel;
import com.dgut.skillmatch.model.LearningPath;
import com.dgut.skillmatch.model.LearningPathItem;
import com.dgut.skillmatch.model.PathStatus;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.repository.LearningPathDao;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Delayed checkbox command. The discovery read is ACTIVE; the transaction can see a newer status. */
class LearningPathProgressBoundaryTest {
    private static final long STUDENT = 4_294_967_311L, PATH = 6_000_000_021L, ITEM = 7_000_000_031L;
    private static final Session OWNER = new Session(23, "learner", Role.STUDENT, "Learner");

    private static final class Fixture {
        final AccessService access = mock(AccessService.class);
        final Connection conn = mock(Connection.class);
        final PreparedStatement guard = mock(PreparedStatement.class), member = mock(PreparedStatement.class), write = mock(PreparedStatement.class);
        final LearningPathService service;
        boolean done, pendingDone, locked, itemPresent = true;
        int writes;

        Fixture(PathStatus statusAtWrite, boolean initialDone) throws Exception {
            done = pendingDone = initialDone;
            var dao = spy(new LearningPathDao(null));
            doReturn(Optional.of(new LearningPathItem(ITEM, PATH, 11, "Skill", null, null,
                    1, 2, done, null))).when(dao).findItemById(ITEM);
            doReturn(Optional.of(new LearningPath(PATH, STUDENT, 41, "Plan", PathStatus.ACTIVE, null)))
                    .when(dao).findById(PATH);
            var db = mock(ConnectionManager.class);
            when(db.getConnection()).thenReturn(conn);
            when(conn.getAutoCommit()).thenReturn(true);
            when(conn.prepareStatement(anyString())).thenAnswer(inv -> {
                String sql = inv.<String>getArgument(0).replaceAll("\\s+", " ").trim();
                if (sql.equals("SELECT id FROM learning_paths WHERE id = ? AND student_id = ? AND status = 'ACTIVE' FOR UPDATE")) return guard;
                if (sql.equals("SELECT id FROM learning_path_items WHERE id = ? AND path_id = ? FOR UPDATE")) return member;
                if (sql.equals("UPDATE learning_path_items SET done = ? WHERE id = ?")) return write;
                throw new AssertionError("Unexpected SQL: " + sql);
            });
            var rs = mock(ResultSet.class);
            when(guard.executeQuery()).thenAnswer(inv -> {
                verify(guard).setLong(1, PATH);
                verify(guard).setLong(2, STUDENT);
                locked = true;
                return rs;
            });
            when(rs.next()).thenReturn(statusAtWrite == PathStatus.ACTIVE);
            var itemRow = mock(ResultSet.class);
            when(member.executeQuery()).thenAnswer(inv -> {
                assertTrue(locked, "parent must be locked before item");
                verify(member).setLong(1, ITEM);
                verify(member).setLong(2, PATH);
                return itemRow;
            });
            when(itemRow.next()).thenAnswer(inv -> itemPresent);
            doAnswer(inv -> { done = pendingDone; return null; }).when(conn).commit();
            doAnswer(inv -> { pendingDone = done; return null; }).when(conn).rollback();
            final boolean[] requested = new boolean[1];
            doAnswer(inv -> { requested[0] = inv.<Integer>getArgument(1) == 1; return null; })
                    .when(write).setInt(eq(1), anyInt());
            when(write.executeUpdate()).thenAnswer(inv -> {
                verify(write).setLong(2, ITEM);
                writes++;
                pendingDone = requested[0];
                return 1;
            });
            service = new LearningPathService(access, new TransactionManager(db), dao,
                    null, null, null, null, null);
        }
    }

    @Test void completionWinsBeforeLateCheck() throws Exception { terminal(PathStatus.COMPLETED, false); }
    @Test void archiveWinsBeforeLateUncheck() throws Exception { terminal(PathStatus.ARCHIVED, true); }

    private void terminal(PathStatus status, boolean before) throws Exception {
        Fixture f = new Fixture(status, before);
        BusinessException e = null;
        try { f.service.markItemDone(OWNER, ITEM, !before); }
        catch (BusinessException failure) { e = failure; }
        assertNotNull(e, () -> "late " + status + " command: attempted writes=" + f.writes
                + ", before=" + before + ", committed=" + f.done);
        assertEquals("BIZ-003", e.getErrorCode());
        assertEquals(before, f.done);
        assertEquals(0, f.writes);
        verify(f.conn).rollback();
        verify(f.conn, never()).commit();
    }

    @Test void movedOrDeletedStepCannotBeWritten() throws Exception {
        var f = new Fixture(PathStatus.ACTIVE, false);
        f.itemPresent = false;
        assertThrows(BusinessException.class, () -> f.service.markItemDone(OWNER, ITEM, true));
        assertEquals(0, f.writes);
        assertFalse(f.done);
        verify(f.conn).rollback();
    }

    @Test void unchangedActiveRequestStillSucceeds() throws Exception {
        var f = new Fixture(PathStatus.ACTIVE, true);
        f.service.markItemDone(OWNER, ITEM, true);
        assertTrue(f.done);
        verify(f.conn).commit();
    }

    @Test void activeOwnerCanCheckOrUncheck() throws Exception {
        for (boolean before : new boolean[]{false, true}) {
            Fixture f = new Fixture(PathStatus.ACTIVE, before);
            f.service.markItemDone(OWNER, ITEM, !before);
            assertEquals(!before, f.done);
            assertEquals(1, f.writes);
            assertTrue(f.locked, "write must use current path on the same transaction");
            verify(f.access).checkStudentAccess(OWNER, STUDENT, AccessLevel.EDIT);
            verify(f.conn).commit();
        }
    }
}
