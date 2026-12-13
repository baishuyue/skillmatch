package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.model.EducationRequirement;
import com.dgut.skillmatch.model.EmploymentType;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.model.WorkMode;
import com.dgut.skillmatch.repository.JobComparisonDao.Listing;
import com.dgut.skillmatch.service.Session;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class JobComparisonSelectionTest {
    @Test
    void uniqueInSelectionOrderAndBoundedEvenIfAllTitlesMatch() {
        var tray = new JobComparisonSelection();
        for (int id : new int[]{3, 2, 3, 1, 4}) tray.add(job(id));
        assertEquals(List.of(3L, 2L, 1L), tray.ids());
        assertFalse(tray.contains(4));
        var snapshot = tray.ids();
        tray.remove(2);
        tray.add(job(4));
        assertEquals(List.of(3L, 1L, 4L), tray.jobs().stream().map(Listing::id).toList());
        assertEquals(List.of(3L, 2L, 1L), snapshot);
        tray.clear();
        assertTrue(tray.jobs().isEmpty());
    }

    @Test
    void loggingOutAndSwitchingUsersDetachOldCallbacksAndDiscardPicks() {
        var sessions = new SessionManager();
        assertNull(sessions.comparison());
        var owner = new Session(1, "a", Role.STUDENT, "甲");
        sessions.login(owner);
        var first = sessions.comparison();
        first.add(job(3));
        sessions.logout();
        assertNull(sessions.comparison());
        sessions.login(owner);
        assertNotSame(first, sessions.comparison());
        assertTrue(sessions.comparison().jobs().isEmpty());
        sessions.comparison().add(job(1));
        sessions.login(new Session(2, "b", Role.STUDENT, "乙"));
        first.add(job(2));
        assertTrue(sessions.comparison().jobs().isEmpty());
    }

    @Test
    void noComparisonTrayForStaffEvenInStudentWorkspace() {
        var sessions = new SessionManager();
        for (Role role : List.of(Role.ADMIN, Role.ADVISOR)) {
            sessions.login(new Session(3, "staff", role, "老师"));
            assertNull(sessions.comparison());
            sessions.openStudent(2, "2026", "乙");
            assertNull(sessions.comparison());
        }
    }

    private static Listing job(long id) {
        return new Listing(id, "软件开发", "某单位", "东莞", null, null, EmploymentType.BOTH,
                WorkMode.HYBRID, EducationRequirement.ANY, null, null);
    }
}
