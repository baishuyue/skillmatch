package com.dgut.skillmatch.stress;

import com.dgut.skillmatch.DbFixture;
import com.dgut.skillmatch.database.ConnectionManager;
import com.dgut.skillmatch.database.TransactionManager;
import com.dgut.skillmatch.model.JobSummary;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.repository.JobCategoryDao;
import com.dgut.skillmatch.repository.JobDao;
import com.dgut.skillmatch.repository.JobMajorDao;
import com.dgut.skillmatch.repository.JobSkillDao;
import com.dgut.skillmatch.repository.SkillDao;
import com.dgut.skillmatch.repository.StudentDao;
import com.dgut.skillmatch.repository.UserDao;
import com.dgut.skillmatch.service.AccessService;
import com.dgut.skillmatch.service.JobService;
import com.dgut.skillmatch.service.Session;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ST-09 大数据量:自建 110 个 PUBLISHED 岗位(种子扩展到 100+)验证:
 * - 分页:全页遍历无重复无遗漏(id 集合与 SQL 全集一致)、
 *   越尾页空页但 total 不变、末页条数 = total - 前页数;
 * - 排序:id desc / id asc 全集严格单调;
 * - 过滤:城市精确过滤与 SQL 计数一致、组合过滤(关键词+城市+用工+办公+排序)一致;
 * - 性能:预热后列表首屏查询 < 500ms(附录 L 口径)。
 *
 * <p>岗位标题 t-vol- 前缀,@AfterAll 直删(jobs 下游 job_skills/job_majors 级联);
 * 关键词「t-vol」天然过滤种子岗位,计数与种子数据无关(可重复)。
 * 夹具用户 t- 前缀,由 wipeTestRows 清理。
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class JobListVolumeTest {

    private static final String[] CITIES = {"广州", "深圳", "东莞", "珠海", "佛山"};
    private static long studentUser;

    @BeforeAll
    static void seedVolumeJobs() {
        DbFixture.wipeTestRows();
        studentUser = DbFixture.insertTestUser("t-volstu", Role.STUDENT, "容量生");
        DbFixture.insertTestStudent(studentUser, "20249501", "容量生", true);
        DbFixture.manager().withConn(conn -> {
            DbFixture.guard(conn);
            try (var ps = conn.prepareStatement(
                    "INSERT INTO jobs (title, category_id, company_name, city, salary_min,"
                            + " salary_max, education_requirement, description,"
                            + " employment_type, work_mode, status, source, published_at)"
                            + " VALUES (?, 1, ?, ?, ?, ?, 'BACHELOR', ?,"
                            + " 'FULL_TIME', 'ONSITE', 'PUBLISHED', 't-vol', NOW())")) {
                for (int i = 1; i <= 110; i++) {
                    ps.setString(1, String.format("t-vol-%03d", i));
                    ps.setString(2, "容量科技" + (i % 9 + 1) + "号");
                    ps.setString(3, CITIES[i % CITIES.length]);
                    ps.setInt(4, 3000 + i);
                    ps.setInt(5, 5000 + i);
                    ps.setString(6, "压力测试岗位描述 t-vol-" + i);
                    ps.addBatch();
                }
                ps.executeBatch();
            }
            return null;
        });
        assertEquals(110, DbFixture.count("jobs",
                "WHERE status = 'PUBLISHED' AND title LIKE 't-vol-%'"),
                "应就绪 110 个已发布测试岗位(前置)");
    }

    @AfterAll
    static void cleanUp() {
        DbFixture.manager().withConn(conn -> {
            DbFixture.guard(conn);
            try (Statement st = conn.createStatement()) {
                st.execute("DELETE FROM jobs WHERE title LIKE 't-vol-%'");
            }
            return null;
        });
        DbFixture.wipeTestRows();
    }

    // ------------------------------------------------------------ 分页正确性

    @Test
    @Order(1)
    @DisplayName("ST-09 分页:全页遍历无重复无遗漏,越尾页空页,末页条数闭合")
    void paginationCoversAllRowsExactlyOnce() {
        JobService jobs = jobService();
        Session stu = studentSession();
        Set<Long> collected = new HashSet<>();
        List<Integer> pageSizes = new ArrayList<>();
        for (int page = 1; page <= 5; page++) {
            JobService.JobPage result = jobs.searchPublishedJobs(stu,
                    new JobDao.JobSearch("t-vol", null, null, null, null,
                            null, null, page, 25));
            assertEquals(110, result.total(), "第 " + page + " 页 total 恒为全集 110");
            assertEquals(page, result.page(), "页码回显一致");
            if (page <= 4) {
                assertEquals(25, result.jobs().size(),
                        "第 " + page + " 页应满页 25 条");
            } else {
                assertEquals(10, result.jobs().size(),
                        "末页条数 = 110 - 4*25 = 10");
            }
            for (JobSummary summary : result.jobs()) {
                assertTrue(summary.id() > 0, "行 id 有效");
                pageSizes.add(1);
                collected.add(summary.id());
            }
        }
        assertEquals(110, collected.size(), "110 行无重复收集");
        assertEquals(tVolIds(), collected, "分页并集与 SQL 全集一致(无遗漏)");

        JobService.JobPage beyond = jobs.searchPublishedJobs(stu,
                new JobDao.JobSearch("t-vol", null, null, null, null,
                        null, null, 6, 25));
        assertEquals(0, beyond.jobs().size(), "越尾页空页");
        assertEquals(110, beyond.total(), "越尾页 total 不变");
        assertEquals(5, beyond.totalPages(), "总页数 = ceil(110/25) = 5");
    }

    // ------------------------------------------------------------ 排序正确性

    @Test
    @Order(2)
    @DisplayName("ST-09 排序:id desc / id asc 全集严格单调(单页全取 110)")
    void sortOrderStrictAcrossFullSet() {
        JobService jobs = jobService();
        Session stu = studentSession();
        List<JobSummary> desc = jobs.searchPublishedJobs(stu,
                new JobDao.JobSearch("t-vol", null, null, null, null,
                        "id", "desc", 1, 150)).jobs();
        assertEquals(110, desc.size(), "大页单页取全 110 条");
        for (int i = 1; i < desc.size(); i++) {
            assertTrue(desc.get(i - 1).id() > desc.get(i).id(),
                    "id desc 应严格递减(第 " + i + " 位)");
        }
        List<JobSummary> asc = jobs.searchPublishedJobs(stu,
                new JobDao.JobSearch("t-vol", null, null, null, null,
                        "id", "asc", 1, 150)).jobs();
        for (int i = 1; i < asc.size(); i++) {
            assertTrue(asc.get(i - 1).id() < asc.get(i).id(),
                    "id asc 应严格递增(第 " + i + " 位)");
        }
    }

    // ------------------------------------------------------------ 城市过滤一致性

    @Test
    @Order(3)
    @DisplayName("ST-09 过滤:城市精确过滤与 SQL 计数一致,不存在的城市空结果")
    void cityFilterMatchesSqlCount() {
        JobService jobs = jobService();
        Session stu = studentSession();
        String city = CITIES[0];
        long expected = DbFixture.queryLong("SELECT COUNT(*) FROM jobs"
                + " WHERE status = 'PUBLISHED' AND title LIKE 't-vol-%' AND city = '" + city + "'");
        assertTrue(expected >= 20, "每城应约 22 条(实际 " + expected + ")");
        JobService.JobPage filtered = jobs.searchPublishedJobs(stu,
                new JobDao.JobSearch("t-vol", null, city, null, null,
                        null, null, 1, 25));
        assertEquals(expected, filtered.total(), "城市过滤 total 与 SQL 计数一致");
        for (JobSummary summary : filtered.jobs()) {
            assertEquals(city, summary.city(), "返回行城市应全部精确匹配");
        }
        JobService.JobPage nowhere = jobs.searchPublishedJobs(stu,
                new JobDao.JobSearch("t-vol", null, "不存在的城市", null, null,
                        null, null, 1, 25));
        assertEquals(0, nowhere.total(), "不存在的城市空结果");
        assertEquals(0, nowhere.jobs().size(), "空城市无返回行");
    }

    // ------------------------------------------------------------ 组合过滤 + 分页

    @Test
    @Order(4)
    @DisplayName("ST-09 组合过滤:关键词+城市+用工+办公+薪资排序与 SQL 计数一致;不匹配用工空")
    void combinedFilterWithPagination() {
        JobService jobs = jobService();
        Session stu = studentSession();
        String city = CITIES[1];
        long expected = DbFixture.queryLong(
                "SELECT COUNT(*) FROM jobs WHERE status = 'PUBLISHED'"
                        + " AND title LIKE 't-vol-%' AND city = '" + city + "'");
        List<Integer> salaryDesc = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        int page = 1;
        JobService.JobPage result = null;
        do {
            result = jobs.searchPublishedJobs(stu,
                    new JobDao.JobSearch("t-vol", null, city, "FULL_TIME", "ONSITE",
                            "salary_min", "desc", page, 25));
            assertEquals(expected, result.total(), "组合过滤 total 与 SQL 计数一致");
            for (JobSummary summary : result.jobs()) {
                assertEquals(city, summary.city(), "组合过滤返回行城市精确匹配");
                assertTrue(summary.salaryMin() >= 3001 && summary.salaryMin() <= 3110,
                        "薪资落在自建区间");
                salaryDesc.add(summary.salaryMin());
                seen.add(summary.id());
            }
            page++;
        } while (!result.jobs().isEmpty() && page <= 10);
        assertEquals(expected, seen.size(), "组合过滤分页并集无重复无遗漏");
        for (int i = 1; i < salaryDesc.size(); i++) {
            assertTrue(salaryDesc.get(i - 1) >= salaryDesc.get(i),
                    "salary_min desc 全集非升序(允许并列时 id 兜底)");
        }
        JobService.JobPage internship = jobs.searchPublishedJobs(stu,
                new JobDao.JobSearch("t-vol", null, null, "INTERNSHIP", null,
                        null, null, 1, 25));
        assertEquals(0, internship.total(), "自建岗位全部 FULL_TIME:INTERNSHIP 过滤空");
        assertEquals(0, internship.jobs().size(), "INTERNSHIP 过滤无返回行");
    }

    // ------------------------------------------------------------ 首屏性能

    @Test
    @Order(5)
    @DisplayName("ST-09 性能:预热后列表首屏(110 岗位库)查询 < 500ms")
    void warmFirstScreenUnder500Ms() {
        JobService jobs = jobService();
        Session stu = studentSession();
        jobs.searchPublishedJobs(stu, new JobDao.JobSearch("t-vol", null, null,
                null, null, null, null, 1, 25));
        long start = System.nanoTime();
        JobService.JobPage firstScreen = jobs.searchPublishedJobs(stu,
                new JobDao.JobSearch("t-vol", null, null, null, null,
                        null, null, 1, 25));
        long elapsed = System.nanoTime() - start;
        assertEquals(25, firstScreen.jobs().size(), "首屏条数正常");
        assertTrue(elapsed < 500_000_000L,
                "列表首屏 < 500ms(实测 " + (elapsed / 1_000_000) + " ms)");
    }

    // ------------------------------------------------------------ 助手与装配

    private static Set<Long> tVolIds() {
        return DbFixture.manager().withConn(conn -> {
            DbFixture.guard(conn);
            try (Statement st = conn.createStatement();
                 ResultSet rs = st.executeQuery(
                         "SELECT id FROM jobs WHERE title LIKE 't-vol-%'")) {
                Set<Long> ids = new HashSet<>();
                while (rs.next()) {
                    ids.add(rs.getLong(1));
                }
                return ids;
            }
        });
    }

    private static JobService jobService() {
        ConnectionManager m = DbFixture.manager();
        return new JobService(new AccessService(new UserDao(m), new StudentDao(m)),
                new TransactionManager(m), new JobDao(m), new JobSkillDao(m),
                new JobMajorDao(m), new JobCategoryDao(m), new SkillDao(m),
                new com.dgut.skillmatch.repository.AuditLogDao(m));
    }

    private static Session studentSession() {
        return new Session(studentUser, "t-volstu", Role.STUDENT, "容量生");
    }
}