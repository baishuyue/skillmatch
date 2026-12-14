package com.dgut.skillmatch.ui;

import com.dgut.skillmatch.exception.ValidationException;
import com.dgut.skillmatch.model.EmploymentType;
import com.dgut.skillmatch.model.RemotePreference;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.repository.JobDao.JobSearch;
import com.dgut.skillmatch.repository.JobDao.KeywordScope;
import com.dgut.skillmatch.service.JobAlertService.AlertConditions;
import com.dgut.skillmatch.service.Session;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class JobBrowseStateTest {
    private final JobSearch query = new JobSearch("Redis", 1L, "东莞", "INTERNSHIP", "HYBRID",
            "salary_min", "DESC", 2, 10, 5000, 7000, KeywordScope.TEXT_AND_REQUIREMENTS);

    @Test
    void exportAndPagingChangeOnlyTheWindow() {
        JobSearch export = query.atPage(1, 500);
        assertEquals(1, export.page());
        assertEquals(500, export.pageSize());
        assertEquals(query, export.atPage(2, 10));
    }

    @Test
    void alertPreservesBothSalaryBoundsAndSupportedConditionsButNeverInventsKeywordSupport() {
        var alert = JobFilters.asAlert(query);
        assertEquals(new AlertConditions(1L, "东莞", 5000, 7000,
                EmploymentType.INTERNSHIP, RemotePreference.HYBRID), alert);
        var back = JobFilters.fromAlert(alert);
        assertNull(back.keyword());
        assertEquals(1, back.page());
        assertEquals(alert, JobFilters.asAlert(back));
        var any = new AlertConditions(null, null, 8000, null, null, RemotePreference.ANY);
        assertEquals(any, JobFilters.asAlert(JobFilters.fromAlert(any)));
    }

    @Test
    void rejectsNonNumericInvertedOrOutOfRangePayBeforeLoading() {
        assertNull(JobFilters.amount(null));
        assertEquals(0, JobFilters.amount("0"));
        assertThrows(ValidationException.class, () -> JobFilters.amount("5k"));
        assertThrows(ValidationException.class, () -> JobFilters.amount("9999999999999999"));
        for (int[] bounds : new int[][]{{5001, 5000}, {-1, 5000}, {5000, 1000001}}) {
            var alert = new AlertConditions(null, null, bounds[0], bounds[1], null, RemotePreference.ANY);
            assertThrows(ValidationException.class, () -> JobFilters.fromAlert(alert));
        }
    }

    @Test
    void bookmarkOnlyFollowsTheCurrentStudentLoginAndRejectsOldCallbacks() {
        SessionManager sessions = new SessionManager();
        Session owner = new Session(1, "a", Role.STUDENT, "甲");
        sessions.login(owner);
        var first = sessions.comparison();
        sessions.rememberJobs(first, query, 9L);
        assertEquals(new SessionManager.JobBookmark(query, 9L), sessions.jobBookmark());
        sessions.logout();
        assertNull(sessions.jobBookmark());
        sessions.login(owner);
        sessions.rememberJobs(first, query, 9L);
        assertNull(sessions.jobBookmark());
        for (Role employee : new Role[]{Role.ADVISOR, Role.ADMIN}) {
            sessions.login(new Session(2, "staff", employee, "老师"));
            sessions.rememberJobs(sessions.comparison(), query, 9L);
            assertNull(sessions.jobBookmark());
        }
    }
}
