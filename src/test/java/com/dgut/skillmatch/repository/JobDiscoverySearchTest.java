package com.dgut.skillmatch.repository;

import com.dgut.skillmatch.DbFixture;
import com.dgut.skillmatch.model.JobAlert;
import com.dgut.skillmatch.model.JobSummary;
import com.dgut.skillmatch.model.RemotePreference;
import com.dgut.skillmatch.repository.JobDao.JobSearch;
import com.dgut.skillmatch.repository.JobDao.KeywordScope;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class JobDiscoverySearchTest {
    private static final String CITY = "发车牌测试市";
    private static JobDao jobs;

    @BeforeAll
    static void prepare() {
        DbFixture.ensureReady();
        jobs = new JobDao(DbFixture.manager());
        remove();
        DbFixture.manager().withConn(c -> {
            DbFixture.guard(c);
            try (var insert = c.prepareStatement("""
                    INSERT INTO jobs(title, category_id, company_name, city, salary_min, salary_max,
                        education_requirement, description, responsibilities, status, source, published_at)
                    VALUES (?,1,'测试单位',?,?,?,'ANY','岗位说明','输出月度复盘',?,'t-discovery',NOW())
                    """)) {
                Integer[][] salaries = {{3000, 5000}, {5000, 6000}, {7000, null}, {null, null}, {null, 4900},
                        {8000, 9000}, {5000, 6000}, {5000, 6000}};
                for (int i = 0; i < salaries.length; i++) {
                    insert.setString(1, "t-discovery-" + i);
                    insert.setString(2, CITY);
                    insert.setObject(3, salaries[i][0]);
                    insert.setObject(4, salaries[i][1]);
                    insert.setString(5, i == 6 ? "ARCHIVED" : i == 7 ? "DRAFT" : "PUBLISHED");
                    insert.addBatch();
                }
                insert.executeBatch();
            }
            try (var statement = c.createStatement()) {
                assertEquals(6, statement.executeUpdate("""
                        INSERT INTO job_skills(job_id, skill_id, importance, min_level)
                        SELECT j.id,k.id,'REQUIRED',3 FROM jobs j JOIN skills k ON k.name IN ('Redis','JavaScript')
                        WHERE j.source='t-discovery' AND j.title IN ('t-discovery-1','t-discovery-6','t-discovery-7')
                        """));
            }
        });
    }

    @AfterAll
    static void remove() {
        DbFixture.manager().withConn(c -> {
            DbFixture.guard(c);
            try (var statement = c.createStatement()) {
                statement.executeUpdate("DELETE FROM jobs WHERE source='t-discovery'");
            }
        });
    }

    private static JobSearch search(String keyword, Integer min, Integer max) {
        return new JobSearch(keyword, null, CITY, null, null, "salary_min", "ASC",
                1, 10, min, max, KeywordScope.TEXT_AND_REQUIREMENTS);
    }

    @Test
    void summaryMarksSeededButNeverPromotesUnverifiedRecords() {
        var admin = jobs.listAllForAdmin();
        assertTrue(admin.stream().anyMatch(JobSummary::seeded));
        assertTrue(admin.stream().filter(JobSummary::seeded).allMatch(s -> "演示样例".equals(s.sourceLabel())));
        var published = jobs.searchPublished(new JobSearch(null, null, null, null, null,
                "published_at", "DESC", 1, 500));
        assertTrue(published.stream().anyMatch(JobSummary::seeded));
        assertFalse(jobs.searchPublished(search(null, null, null)).isEmpty());
        assertTrue(jobs.searchPublished(search(null, null, null)).stream()
                .allMatch(s -> !s.seeded() && "来源未核验".equals(s.sourceLabel())));
    }

    @Test
    void overlapBoundariesNegotiableAndCountAgreeWithAlert() {
        var q = search(null, 5000, 7000);
        assertEquals(List.of("t-discovery-0", "t-discovery-1", "t-discovery-2", "t-discovery-3"),
                jobs.searchPublished(q).stream().map(JobSummary::title).toList());
        assertEquals(4, jobs.countPublished(q));
        var alert = new JobAlert(1, 1, null, CITY, 5000, 7000, null, RemotePreference.ANY,
                true, LocalDateTime.of(2020, 1, 1, 0, 0));
        assertEquals(4, new JobAlertDao(DbFixture.manager()).countNewMatches(alert));
        assertEquals(3, jobs.countPublished(search(null, 7001, null)));
        assertEquals(3, jobs.countPublished(search(null, null, 4000)));
    }

    @Test
    void paginationAndFullExportHaveTheSameOrderAndNoDuplicates() {
        var query = search("月度复盘", null, null);
        var first = jobs.searchPublished(query.atPage(1, 3));
        var second = jobs.searchPublished(query.atPage(2, 3));
        assertEquals(6, jobs.countPublished(query));
        assertEquals(jobs.searchPublished(query.atPage(1, 500)),
                java.util.stream.Stream.concat(first.stream(), second.stream()).distinct().toList());
        assertNull(second.getLast().salaryMin());
    }

    @Test
    void exactSkillAndDutiesExpandOnlyLibrarySearchAndNeverIncludeDrafts() {
        var q = search("Redis", 6000, 6000);
        assertEquals(1, jobs.countPublished(q));
        assertEquals("t-discovery-1", jobs.searchPublished(q).getFirst().title());
        assertEquals(0, jobs.countPublished(search("Java", null, null)));
        assertEquals(0, jobs.countPublished(search("%", null, null)));
        assertEquals(0, jobs.countPublished(new JobSearch("Redis", null, CITY, null, null,
                "published_at", "DESC", 1, 10)));
    }
}
