package com.dgut.skillmatch.service;

import com.dgut.skillmatch.DbFixture;
import com.dgut.skillmatch.competition.CompetitivenessCalculator;
import com.dgut.skillmatch.competition.CoverageMetric;
import com.dgut.skillmatch.competition.JobCompetitionCalculator;
import com.dgut.skillmatch.competition.PeerPool;
import com.dgut.skillmatch.database.ConnectionManager;
import com.dgut.skillmatch.exception.AuthenticationException;
import com.dgut.skillmatch.exception.ValidationException;
import com.dgut.skillmatch.model.Job;
import com.dgut.skillmatch.model.JobSkill;
import com.dgut.skillmatch.model.RequirementType;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.model.StudentSkill;
import com.dgut.skillmatch.repository.JobCategoryDao;
import com.dgut.skillmatch.repository.JobDao;
import com.dgut.skillmatch.repository.JobSkillDao;
import com.dgut.skillmatch.repository.MajorDao;
import com.dgut.skillmatch.repository.StudentDao;
import com.dgut.skillmatch.repository.StudentSkillDao;
import com.dgut.skillmatch.repository.UserDao;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P8-D 岗位竞争度测试(§4.3-§4.6/§8.4/§8.5):
 * - 纯逻辑:竞争指数五元组权重(30/25/20/15/10)与等级边界(40、70 归「中」)、
 *   薪资吸引力截断 [0,1.5] 归一与中性值、空池聚合全 0(无候选人 → 指数极低)、
 *   排名同分不晋级、稀缺度公式与截断;
 * - 集成:张三对 J01 的确定性分析(你的覆盖率 = CoverageMetric 真实口径
 *   8/8.5;池 = 3 演示 + 120 合成 = 123;匹配数/平均/最高/排名按同种子池复算,
 *   合成同伴覆盖用 PeerPool 原始值)、薪资吸引力按同类 PUBLISHED 岗位
 *   薪资中位数复算(截断归一);
 * - 权限(§8.4):requireLogin(未登录 AUTH-003),非学生与无档案学生账号
 *   只看聚合(无你的覆盖率/排名)且不写审计;岗位不存在拦截;
 * - 措辞:全为正向表达,不出现候选人姓名与「击败/碾压」式人身比较。
 */
class JobCompetitionServiceTest {

    private static long zhangsanUser;
    private static long zhangsanId;
    private static long j01Id;
    private static long studentUser;
    private static long teacherUser;
    private static long adminUser;
    private static long noProfileUser;

    @BeforeAll
    static void seedFixture() {
        DbFixture.wipeTestRows();
        cleanLeftoverTestJobs();
        zhangsanUser = DbFixture.queryLong(
                "SELECT user_id FROM students WHERE student_no = '202442330101'");
        zhangsanId = DbFixture.queryLong(
                "SELECT id FROM students WHERE student_no = '202442330101'");
        j01Id = DbFixture.queryLong(
                "SELECT id FROM jobs WHERE title = 'Java 后端开发实习生' LIMIT 1");
        studentUser = DbFixture.insertTestUser("t-jcstu", Role.STUDENT, "测竞岗生");
        DbFixture.insertTestStudent(studentUser, "202442339401",
                "测竞岗生", true);
        teacherUser = DbFixture.insertTestUser("t-jctea", Role.ADVISOR, "测竞岗师");
        adminUser = DbFixture.insertTestUser("t-jcadm", Role.ADMIN, "测竞岗管");
        noProfileUser = DbFixture.insertTestUser("t-jcnostu", Role.STUDENT, "无档案生");
    }

    @AfterAll
    static void cleanUp() {
        cleanLeftoverTestJobs();
        DbFixture.wipeTestRows();
    }

    // ------------------------------------------------------------ 纯逻辑

    @Test
    @DisplayName("竞争指数公式:权重 30/25/20/15/10,一位小数;等级 40、70 归「中」")
    void indexFormulaWeightsAndLevelBoundaries() {
        assertEquals(1.0, JobCompetitionCalculator.W_MATCH_RATE
                + JobCompetitionCalculator.W_AVG_COVERAGE
                + JobCompetitionCalculator.W_TOP_COVERAGE
                + JobCompetitionCalculator.W_SKILL_RARITY
                + JobCompetitionCalculator.W_SALARY, 1e-9, "权重和为 1");

        assertEquals(0.0, JobCompetitionCalculator.index(
                new JobCompetitionCalculator.IndexParts(0, 0, 0, 0, 0)), 1e-9,
                "五元组全 0 → 指数 0");
        assertEquals(100.0, JobCompetitionCalculator.index(
                new JobCompetitionCalculator.IndexParts(1, 1, 1, 1, 1)), 1e-9,
                "五元组全 1 → 指数 100");
        assertEquals(67.5, JobCompetitionCalculator.index(
                new JobCompetitionCalculator.IndexParts(
                        0.5, 0.8, 1.0, 0.5, 0.5)), 1e-9,
                "100×(0.30×0.5+0.25×0.8+0.20×1.0+0.15×0.5+0.10×0.5) = 67.5");
        assertEquals(14.4, JobCompetitionCalculator.index(
                new JobCompetitionCalculator.IndexParts(0.48, 0, 0, 0, 0)), 1e-9,
                "保留一位小数:14.43 → 14.4");

        assertEquals("低", JobCompetitionCalculator.levelOf(39.9), "< 40 低");
        assertEquals("中", JobCompetitionCalculator.levelOf(40.0),
                "边界 40 归「中」");
        assertEquals("中", JobCompetitionCalculator.levelOf(70.0),
                "边界 70 归「中」");
        assertEquals("高", JobCompetitionCalculator.levelOf(70.1), "> 70 高");
        assertEquals("低", JobCompetitionCalculator.levelOf(0.0));
        assertEquals("高", JobCompetitionCalculator.levelOf(100.0));
    }

    @Test
    @DisplayName("薪资吸引力:截断 [0,1.5] 后 ÷1.5;样本缺失取中性值 1/1.5")
    void salaryAttractivenessClampAndNeutral() {
        assertEquals(1.0 / 1.5, JobCompetitionCalculator.salaryAttractiveness(
                5000, 5000), 1e-9, "与同类持平 → 1/1.5");
        assertEquals(1.0, JobCompetitionCalculator.salaryAttractiveness(
                6000, 3000), 1e-9, "超出 100% 截断 1.5 → 满 1.0");
        assertEquals(1.0, JobCompetitionCalculator.salaryAttractiveness(
                7500, 5000), 1e-9, "恰好 1.5 倍在截断边界");
        assertEquals(1.0 / 3.0, JobCompetitionCalculator.salaryAttractiveness(
                3000, 6000), 1e-9, "只有同类一半 → 0.5/1.5");
        assertEquals(1.0 / 1.5, JobCompetitionCalculator.salaryAttractiveness(
                5000, 0), 1e-9, "同类样本缺失 → 中性值");
        assertEquals(1.0 / 1.5, JobCompetitionCalculator.salaryAttractiveness(
                0, 5000), 1e-9, "岗位面议 → 中性值");
    }

    @Test
    @DisplayName("聚合与排名:空池全 0(无候选人);阈值 0.6 含边界;同分不晋级")
    void aggregatesRankAndRarityPureLogic() {
        JobCompetitionCalculator.CoverageAggregates empty =
                JobCompetitionCalculator.aggregates(List.of());
        assertEquals(0, empty.matchedCount(), "无候选人 → 0 匹配");
        assertEquals(0.0, empty.matchRate(), 1e-9);
        assertEquals(0.0, empty.avgCoverage(), 1e-9);
        assertEquals(0.0, empty.topCoverage(), 1e-9);
        assertEquals(0.0, JobCompetitionCalculator.index(
                        new JobCompetitionCalculator.IndexParts(
                                empty.matchRate(), empty.avgCoverage(),
                                empty.topCoverage(), 0, 0)), 1e-9,
                "无候选人 → 指数 0(低竞争)");

        JobCompetitionCalculator.CoverageAggregates mixed =
                JobCompetitionCalculator.aggregates(List.of(0.2, 0.6, 0.9));
        assertEquals(2, mixed.matchedCount(), "≥ 0.6 视为匹配(含边界 0.6)");
        assertEquals(2.0 / 3.0, mixed.matchRate(), 1e-9);
        assertEquals((0.2 + 0.6 + 0.9) / 3.0, mixed.avgCoverage(), 1e-9);
        assertEquals(0.9, mixed.topCoverage(), 1e-9);

        assertEquals(2, JobCompetitionCalculator.rankOf(0.8,
                List.of(0.9, 0.8, 0.5)), "只有 0.9 严格高于本人 → 排名 2");
        assertEquals(1, JobCompetitionCalculator.rankOf(0.8, List.of()));
        assertEquals(1, JobCompetitionCalculator.rankOf(1.0, List.of(1.0)),
                "同分不算「高于」,不晋级");
        assertEquals(3, JobCompetitionCalculator.rankOf(0.0, List.of(0.5, 1.0)));

        assertEquals(0.0, JobCompetitionCalculator.skillRarity(List.of()),
                1e-9, "无必需技能 → 无稀缺度");
        assertEquals(0.0, JobCompetitionCalculator.skillRarity(
                List.of(1.0, 1.0, 1.0)), 1e-9, "人人全掌握 → 0");
        assertEquals(1.0, JobCompetitionCalculator.skillRarity(
                List.of(0.0, 0.0)), 1e-9, "无人掌握 → 1");
        assertEquals(0.25, JobCompetitionCalculator.skillRarity(
                List.of(0.5, 1.0)), 1e-9);
        assertEquals(0.0, JobCompetitionCalculator.skillRarity(
                List.of(1.5)), 1e-9, "平均掌握比例 > 1 时截断回 0");
    }

    // ------------------------------------------------------------ 集成:本人分析

    @Test
    @DisplayName("张三对 J01:8/8.5 真实口径;池 123;匹配/平均/最高/排名按同种子池复算")
    void zhangsanJ01YourCoverageRankAndAggregates() {
        JobCompetitionService svc = service();
        JobCompetitionService.CompetitionResult first =
                svc.analyze(zhangsanSession(), j01Id);
        JobCompetitionService.CompetitionResult second =
                svc.analyze(zhangsanSession(), j01Id);

        assertEquals(first.competitionIndex(), second.competitionIndex(), 1e-9,
                "固定种子:两次分析同指数");
        assertEquals(first.matchedCount(), second.matchedCount());
        assertEquals(first.yourRank(), second.yourRank());
        assertEquals(first.skillRarity(), second.skillRarity(), 1e-9);

        assertEquals(8.0 / 8.5, first.yourCoverage(), 1e-9,
                "你的覆盖率:CoverageMetric 真实口径(与推荐引擎同口径)");
        assertEquals(123, first.candidateCount(),
                "池 = 3 名演示学生(排除本人)+ 120 名合成同伴");
        assertEquals(124, first.rankTotal(), "排名分母 = 池 + 本人");
        assertTrue(first.yourRank() >= 1 && first.yourRank() <= 124);

        List<Double> expectedPool = expectedPoolCoverages(zhangsanId);
        assertEquals(123, expectedPool.size());
        long expectedMatched = expectedPool.stream()
                .filter(c -> c >= JobCompetitionCalculator.MATCH_COVERAGE_THRESHOLD).count();
        double expectedSum = 0.0;
        double expectedTop = 0.0;
        for (double coverage : expectedPool) {
            expectedSum += coverage;
            expectedTop = Math.max(expectedTop, coverage);
        }
        assertEquals((int) expectedMatched, first.matchedCount(),
                "匹配数按同种子池复算(合成同伴用 PeerPool 原始覆盖值)");
        assertEquals((double) expectedMatched / expectedPool.size(),
                first.matchRate(), 1e-9);
        assertEquals(expectedSum / expectedPool.size(), first.avgCoverage(), 1e-9);
        assertEquals(expectedTop, first.topCoverage(), 1e-9);
        int expectedRank = 1 + (int) expectedPool.stream()
                .filter(c -> c > 8.0 / 8.5).count();
        assertEquals(expectedRank, first.yourRank(),
                "rank = 1 + 覆盖率高于你的候选人数(同分不晋级)");

        assertEquals(JobCompetitionCalculator.index(
                        new JobCompetitionCalculator.IndexParts(first.matchRate(),
                                first.avgCoverage(), first.topCoverage(),
                                first.skillRarity(), first.salaryAttractiveness())),
                first.competitionIndex(), 1e-9,
                "指数由结果五元组按 §4.3 权重复算一致(锁定服务接线)");
        assertEquals(JobCompetitionCalculator.levelOf(first.competitionIndex()),
                first.level());
        assertTrue(first.skillRarity() > 0 && first.skillRarity() <= 1,
                "稀缺度在 (0,1]:权重降序前缀近似下必有技能未被人人掌握");
        assertFalse(first.insufficient(), "123 名候选人 ≥ 10,样本充足");

        assertEquals(4, first.hotSkills().size(), "J01 必需技能恰好 4 项");
        assertEquals("Java", first.hotSkills().get(0), "权重最高(3.0)居首");
        assertEquals("Redis", first.hotSkills().get(3), "权重最低(1.5)居末");
        assertTrue(first.suggestions().size() >= 1 && first.suggestions().size() <= 3,
                "建议 1-3 条");
        assertTrue(first.suggestions().stream().anyMatch(s -> s.contains("Redis")),
                "Redis 2 级未达 J01 要求 3 级 → 「已接近要求」建议");
    }

    @Test
    @DisplayName("薪资吸引力:同类(同类别 PUBLISHED)岗位薪资中位数复算,截断归一")
    void salaryAttractivenessFromCategoryMedian() {
        ConnectionManager m = DbFixture.manager();
        JobDao jobDao = new JobDao(m);
        Job job = jobDao.findById(j01Id).orElseThrow();
        List<Double> midpoints = jobDao.searchPublished(new JobDao.JobSearch(
                null, job.categoryId(), null, null, null,
                "published_at", "DESC", 1, 200)).stream()
                .filter(j -> j.salaryMin() != null && j.salaryMax() != null)
                .map(j -> (j.salaryMin() + j.salaryMax()) / 2.0)
                .toList();
        long expectedMedian = Math.round(CompetitivenessCalculator.median(midpoints));
        int expectedJobMid = (int) Math.round(
                (job.salaryMin() + job.salaryMax()) / 2.0);
        double expectedAtt = JobCompetitionCalculator.salaryAttractiveness(
                expectedJobMid, expectedMedian);

        JobCompetitionService.CompetitionResult result =
                service().analyze(zhangsanSession(), j01Id);
        assertEquals(midpoints.size(), result.categorySampleSize(),
                "同类薪资样本量按同查询复算");
        assertTrue(result.categorySampleSize() >= 1, "J01 自身在同类样本中");
        assertEquals(expectedMedian, result.categoryMedianSalary(),
                "同类薪资中位数按同查询复算");
        assertEquals(expectedJobMid, result.jobSalaryMidpoint().intValue(),
                "岗位薪资中位数 = (最低+最高)/2");
        assertEquals(expectedAtt, result.salaryAttractiveness(), 1e-9,
                "薪资吸引力:截断 [0,1.5] 后 ÷1.5 归一");
    }

    // ------------------------------------------------------------ 集成:权限与校验

    @Test
    @DisplayName("非学生登录与无档案学生账号只看聚合:无你的覆盖率/排名,不写审计")
    void nonStudentAggregateOnlyWithoutRank() {
        JobCompetitionService svc = service();
        long teacherAuditBefore = DbFixture.count("audit_logs",
                "WHERE user_id = " + teacherUser);

        JobCompetitionService.CompetitionResult byTeacher =
                svc.analyze(teacherSession(), j01Id);
        assertNull(byTeacher.yourCoverage(), "非学生不展示你的覆盖率");
        assertNull(byTeacher.yourRank(), "非学生不展示你的排名");
        assertEquals(124, byTeacher.candidateCount(),
                "4 名演示学生全部入池 + 120 名合成同伴");
        assertEquals(124, byTeacher.rankTotal());
        List<Double> expectedPool = expectedPoolCoverages(-1L);
        assertEquals(124, expectedPool.size());
        int expectedMatched = (int) expectedPool.stream()
                .filter(c -> c >= JobCompetitionCalculator.MATCH_COVERAGE_THRESHOLD).count();
        assertEquals(expectedMatched, byTeacher.matchedCount(),
                "教师视角(无本人可排除)聚合按同池复算");
        assertEquals(teacherAuditBefore, DbFixture.count("audit_logs",
                        "WHERE user_id = " + teacherUser),
                "岗位竞争度不写审计(§8.4:requireLogin 只读聚合)");

        JobCompetitionService.CompetitionResult noProfile =
                svc.analyze(noProfileSession(), j01Id);
        assertNull(noProfile.yourCoverage(), "有账号无档案的学生也只看聚合");
        assertEquals(124, noProfile.candidateCount());
        assertNull(noProfile.yourRank());
    }

    @Test
    @DisplayName("requireLogin:未登录 AUTH-003;岗位不存在拦截;草稿岗位管理员可预览")
    void requireLoginAndJobValidation() {
        JobCompetitionService svc = service();
        AuthenticationException notLoggedIn = assertThrows(
                AuthenticationException.class, () -> svc.analyze(null, j01Id),
                "未登录不能查看竞争分析");
        assertEquals("AUTH-003", notLoggedIn.getErrorCode());

        ValidationException missing = assertThrows(ValidationException.class,
                () -> svc.analyze(zhangsanSession(), 999_999_999L),
                "岗位不存在");
        assertTrue(missing.getMessage().contains("不存在"));

        long draftJobId = insertDraftTestJob("t-jcomp-draft");
        JobCompetitionService.CompetitionResult draft =
                svc.analyze(adminSession(), draftJobId);
        assertEquals(124, draft.candidateCount());
        assertEquals(0, draft.matchedCount(),
                "草稿岗位无技能要求 → 覆盖全 0(合成同伴空要求也记 0),无匹配");
        assertTrue(draft.competitionIndex() >= 0 && draft.competitionIndex() <= 100);
        assertTrue(draft.hotSkills().isEmpty(), "无必需技能 → 热门技能为空");
        assertTrue(draft.suggestions().size() >= 1 && draft.suggestions().size() <= 3);
    }

    // ------------------------------------------------------------ 集成:措辞

    @Test
    @DisplayName("措辞检查:建议全为正向表达,不出现候选人姓名与负向人身比较")
    void wordingPositiveAndAnonymous() {
        JobCompetitionService svc = service();
        List<String> all = new ArrayList<>();
        for (JobCompetitionService.CompetitionResult result : List.of(
                svc.analyze(zhangsanSession(), j01Id),
                svc.analyze(teacherSession(), j01Id),
                svc.analyze(studentSession(), j01Id))) {
            all.addAll(result.suggestions());
            all.addAll(result.hotSkills());
            assertTrue(List.of("低", "中", "高").contains(result.level()),
                    "等级只会是 低/中/高");
        }
        assertFalse(all.isEmpty(), "三种身份至少产出若干条文案");
        for (String text : all) {
            assertFalse(text.contains("击败"), "不用「击败」");
            assertFalse(text.contains("碾压"), "不用「碾压」");
            assertFalse(text.contains("太差"), "不用「太差」");
            assertFalse(text.contains("不合格"), "不用「不合格」");
            assertFalse(text.contains("落后"), "不用「落后」");
            assertFalse(text.contains("糟糕"), "不用「糟糕」");
            assertFalse(text.contains("张三"), "不出现候选人姓名");
            assertFalse(text.contains("李四"));
            assertFalse(text.contains("王五"));
            assertFalse(text.contains("赵六"));
        }
    }

    // ------------------------------------------------------------ 夹具助手

    private static JobCompetitionService service() {
        ConnectionManager m = DbFixture.manager();
        return new JobCompetitionService(
                new AccessService(new UserDao(m), new StudentDao(m)),
                new JobDao(m), new JobSkillDao(m), new StudentDao(m),
                new MajorDao(m), new StudentSkillDao(m), new JobCategoryDao(m));
    }

    private static Session zhangsanSession() {
        return new Session(zhangsanUser, "student01", Role.STUDENT, "张三");
    }

    private static Session studentSession() {
        return new Session(studentUser, "t-jcstu", Role.STUDENT, "测竞岗生");
    }

    private static Session teacherSession() {
        return new Session(teacherUser, "t-jctea", Role.ADVISOR, "测竞岗师");
    }

    private static Session adminSession() {
        return new Session(adminUser, "t-jcadm", Role.ADMIN, "测竞岗管");
    }

    private static Session noProfileSession() {
        return new Session(noProfileUser, "t-jcnostu", Role.STUDENT, "无档案生");
    }

    /** 同种子重复合成同伴池(与服务内部生成路径完全一致)。 */
    private static List<PeerPool.Peer> regeneratePool() {
        ConnectionManager m = DbFixture.manager();
        return PeerPool.syntheticPeers(new MajorDao(m).list(),
                new JobCategoryDao(m).list());
    }

    /**
     * 期望候选人池覆盖率(subjectId &lt; 0 表示不排除任何演示学生):
     * 演示学生按真实画像走 CoverageMetric(与引擎同口径),
     * 合成同伴用 PeerPool 原始覆盖值。
     */
    private static List<Double> expectedPoolCoverages(long subjectId) {
        ConnectionManager m = DbFixture.manager();
        List<JobSkill> required = new JobSkillDao(m).listByJob(j01Id).stream()
                .filter(js -> js.importance() == RequirementType.REQUIRED)
                .toList();
        List<Double> coverages = new ArrayList<>();
        for (String no : List.of("202442330101", "202442330102",
                "202442330103", "202442330104")) {
            long id = DbFixture.queryLong(
                    "SELECT id FROM students WHERE student_no = '" + no + "'");
            if (id == subjectId) {
                continue;
            }
            Map<Long, Integer> levels = new HashMap<>();
            for (StudentSkill skill : new StudentSkillDao(m).listByStudent(id)) {
                levels.put(skill.skillId(), skill.level());
            }
            coverages.add(CoverageMetric.requiredCoverage(required,
                    skillId -> levels.getOrDefault(skillId, 0)));
        }
        for (PeerPool.Peer peer : regeneratePool()) {
            coverages.add(peer.targetJobCoverage());
        }
        return coverages;
    }

    /** 测试草稿岗位(t-jcomp- 前缀,@AfterAll 清理)。 */
    private static long insertDraftTestJob(String title) {
        long categoryId = DbFixture.queryLong(
                "SELECT id FROM job_categories WHERE name = '后端开发' LIMIT 1");
        return DbFixture.manager().withConn(conn -> {
            DbFixture.guard(conn);
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO jobs (title, category_id, company_name, city, salary_min,"
                            + " salary_max, education_requirement, graduation_year_min,"
                            + " graduation_year_max, description, responsibilities,"
                            + " employment_type, work_mode, status, source)"
                            + " VALUES (?, ?, '测试公司', '东莞', 4000, 6000,"
                            + " 'BACHELOR', 2026, 2028, 't-jcomp 岗位描述(测试自建)',"
                            + " 't-jcomp 职责描述(测试自建)', 'INTERNSHIP', 'ONSITE',"
                            + " 'DRAFT', 't-jcomp')",
                    Statement.RETURN_GENERATED_KEYS)) {
                ps.setString(1, title);
                ps.setLong(2, categoryId);
                ps.executeUpdate();
                try (var keys = ps.getGeneratedKeys()) {
                    keys.next();
                    return keys.getLong(1);
                }
            }
        });
    }

    private static void cleanLeftoverTestJobs() {
        DbFixture.manager().withConn(conn -> {
            DbFixture.guard(conn);
            try (Statement st = conn.createStatement()) {
                st.executeUpdate("DELETE FROM jobs WHERE title LIKE 't-jcomp-%'");
                return null;
            }
        });
    }
}