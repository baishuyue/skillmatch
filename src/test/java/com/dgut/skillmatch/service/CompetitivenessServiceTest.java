package com.dgut.skillmatch.service;

import com.dgut.skillmatch.DbFixture;
import com.dgut.skillmatch.competition.CompetitivenessCalculator;
import com.dgut.skillmatch.competition.CoverageMetric;
import com.dgut.skillmatch.competition.PeerPool;
import com.dgut.skillmatch.competition.PercentileCalculator;
import com.dgut.skillmatch.database.ConnectionManager;
import com.dgut.skillmatch.database.TransactionManager;
import com.dgut.skillmatch.exception.AuthorizationException;
import com.dgut.skillmatch.exception.ValidationException;
import com.dgut.skillmatch.model.JobSkill;
import com.dgut.skillmatch.model.RequirementType;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.recommendation.StudentProfile;
import com.dgut.skillmatch.repository.AuditLogDao;
import com.dgut.skillmatch.repository.CareerPreferenceDao;
import com.dgut.skillmatch.repository.CertificateDao;
import com.dgut.skillmatch.repository.ExperienceDao;
import com.dgut.skillmatch.repository.JobCategoryDao;
import com.dgut.skillmatch.repository.JobDao;
import com.dgut.skillmatch.repository.JobMajorDao;
import com.dgut.skillmatch.repository.JobSkillDao;
import com.dgut.skillmatch.repository.MajorDao;
import com.dgut.skillmatch.repository.ProjectDao;
import com.dgut.skillmatch.repository.StudentDao;
import com.dgut.skillmatch.repository.StudentSkillDao;
import com.dgut.skillmatch.repository.UserDao;
import com.dgut.skillmatch.util.JsonUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P8-D 竞争力分析测试(§3.3-§3.6):
 * - 纯逻辑:六维权重/归一封顶/中位数、百分位公式(N-1=0 与 N&lt;10 样本不足)、
 *   合成同伴固定种子确定性、CoverageMetric 与推荐引擎同口径(张三 J01 = 8/8.5);
 * - 集成:张三对 J01 的确定性分析(六维精确值/样本量 124/Redis 联动建议)、
 *   专业/年级筛选收窄样本(期望数按同种子池复算)、样本不足旗标;
 * - 权限:学生本人无审计、学生看他人 AUTH-005、老师(share=1)只读分析写
 *   COMPETITIVENESS_ACCESS 审计、老师(share=0)AUTH-005、管理员放行并审计;
 * - 措辞:全为「提升空间」式正向表达,无「击败/碾压/太差」式人身比较。
 */
class CompetitivenessServiceTest {

    private static long zhangsanUser;
    private static long zhangsanId;
    private static long wangwuId;
    private static long j01Id;
    private static long csMajorId;
    private static long backendCategoryId;

    private static long studentUser;
    private static long studentId;
    private static long teacherUser;
    private static long adminUser;

    @BeforeAll
    static void seedFixture() {
        DbFixture.wipeTestRows();
        cleanLeftoverTestJobs();
        zhangsanUser = DbFixture.queryLong(
                "SELECT user_id FROM students WHERE student_no = '202442330101'");
        zhangsanId = DbFixture.queryLong(
                "SELECT id FROM students WHERE student_no = '202442330101'");
        wangwuId = DbFixture.queryLong(
                "SELECT id FROM students WHERE student_no = '202442330103'");
        j01Id = DbFixture.queryLong(
                "SELECT id FROM jobs WHERE title = 'Java 后端开发实习生' LIMIT 1");
        csMajorId = DbFixture.queryLong(
                "SELECT id FROM majors WHERE name = '计算机科学与技术' LIMIT 1");
        backendCategoryId = DbFixture.queryLong(
                "SELECT id FROM job_categories WHERE name = '后端开发' LIMIT 1");
        studentUser = DbFixture.insertTestUser("t-cstu", Role.STUDENT, "测竞生");
        studentId = DbFixture.insertTestStudent(studentUser, "202442339301",
                "测竞生", true);
        teacherUser = DbFixture.insertTestUser("t-ctea", Role.ADVISOR, "测竞师");
        adminUser = DbFixture.insertTestUser("t-cadm", Role.ADMIN, "测竞管");
    }

    @AfterAll
    static void cleanUp() {
        cleanLeftoverTestJobs();
        DbFixture.wipeTestRows();
    }

    // ------------------------------------------------------------ 纯逻辑

    @Test
    @DisplayName("百分位公式:同分不算超过;N=10 恰好足额;空池样本不足")
    void percentilePureLogic() {
        PercentileCalculator.Percentile alone = PercentileCalculator.percentile(0.5, List.of());
        assertEquals(0.0, alone.value(), 1e-9, "无同伴时百分位无意义,记 0");
        assertEquals(1, alone.sampleSize(), "样本只含本人");
        assertTrue(alone.insufficient(), "N=1 < 10 样本不足");

        PercentileCalculator.Percentile small = PercentileCalculator.percentile(
                0.5, List.of(0.4, 0.6));
        assertEquals(50.0, small.value(), 1e-9, "count(peer<me)/(N-1)×100 = 1/2");
        assertEquals(3, small.sampleSize());
        assertTrue(small.insufficient(), "N=3 < 10 样本不足");

        PercentileCalculator.Percentile tie = PercentileCalculator.percentile(
                0.5, List.of(0.5, 0.5));
        assertEquals(0.0, tie.value(), 1e-9, "同分不算「超过」");

        PercentileCalculator.Percentile enough = PercentileCalculator.percentile(
                10.0, List.of(1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0, 9.0));
        assertEquals(100.0, enough.value(), 1e-9, "全部低于本人 → 100");
        assertEquals(10, enough.sampleSize());
        assertFalse(enough.insufficient(), "N=10 恰好足额");
    }

    @Test
    @DisplayName("六维公式:权重和/归一封顶/中位数(偶数取均值)")
    void calculatorWeightsAndMedian() {
        assertEquals(0.35, CompetitivenessCalculator.score(
                        new CompetitivenessCalculator.Dims(1, 0, 0, 0, 0, 0)), 1e-9,
                "只有目标岗位覆盖 → 权重 0.35");
        assertEquals(0.15, CompetitivenessCalculator.score(
                        new CompetitivenessCalculator.Dims(0, 0, 1, 0, 0, 0)), 1e-9);
        assertEquals(1.0, CompetitivenessCalculator.score(CompetitivenessCalculator.normalize(
                        1, 1, 5, true, 9, 1)), 1e-9,
                "项目 5 个封顶、证书 9 张封顶 → 满维");
        assertEquals(0.5, CompetitivenessCalculator.normalize(
                0, 0, 3, false, 1, 0).certificate(), 1e-9, "1 张证书 → 0.5");
        assertEquals(0.0, CompetitivenessCalculator.normalize(
                0, 0, 0, false, 2, 0).internship(), 1e-9, "无实习 → 0");
        assertEquals(1.0, CompetitivenessCalculator.normalize(
                0, 0, 0, true, 0, 0).internship(), 1e-9, "有实习 → 1");
        assertEquals(2.0, CompetitivenessCalculator.median(List.of(1.0, 3.0)), 1e-9,
                "偶数个样本取中间均值");
        assertEquals(5.0, CompetitivenessCalculator.median(List.of(5.0, 100.0, 1.0)), 1e-9,
                "中位数先排序");
        assertEquals(0.0, CompetitivenessCalculator.median(List.of()), 1e-9);
    }

    @Test
    @DisplayName("合成同伴池:固定种子,两次生成完全一致,规模 120")
    void peerPoolFixedSeedDeterministic() {
        List<PeerPool.Peer> first = regeneratePool();
        List<PeerPool.Peer> second = regeneratePool();
        assertEquals(PeerPool.SYNTHETIC_COUNT, first.size(), "合成规模 120(设计区间 100-200)");
        assertEquals(first, second, "同一库表字典 + 固定种子 → 两次生成完全一致");
    }

    @Test
    @DisplayName("CoverageMetric 与引擎同口径:张三对 J01 必需覆盖 = 8/8.5")
    void coverageGoldenZhangsanJ01() {
        // J01 必需:Java(min3,w3)/MySQL(min3,w2)/Spring Boot(min2,w2)/Redis(min3,w1.5)
        // 张三等级:4/4/3/2 → 加权和 (3+2+2+1)/8.5 = 8/8.5
        List<JobSkill> j01Required = List.of(
                jobSkill(1L, 3, "3.0"),
                jobSkill(24L, 3, "2.0"),
                jobSkill(9L, 2, "2.0"),
                jobSkill(15L, 3, "1.5"));
        Map<Long, Integer> zhangsanLevels = Map.of(1L, 4, 24L, 4, 9L, 3, 15L, 2);
        assertEquals(8.0 / 8.5, CoverageMetric.requiredCoverage(j01Required,
                        skillId -> zhangsanLevels.getOrDefault(skillId, 0)), 1e-9,
                "纯公式:Redis 2/3 → 8/8.5");

        ConnectionManager m = DbFixture.manager();
        StudentProfile profile = zhangsanProfile(m);
        List<JobSkill> dbRequired = new JobSkillDao(m).listByJob(j01Id).stream()
                .filter(js -> js.importance() == RequirementType.REQUIRED)
                .toList();
        assertEquals(8.0 / 8.5, CoverageMetric.requiredCoverage(
                        dbRequired, profile::levelOf), 1e-9,
                "DB 实测:张三真实画像对 J01 必需技能的加权覆盖");
    }

    // ------------------------------------------------------------ 集成:本人分析

    @Test
    @DisplayName("张三对 J01:确定性(两次同分同分位),六维精确值,样本量 124")
    void zhangsanDeterministicAndDims() {
        CompetitivenessService svc = service();
        CompetitivenessService.CompetitivenessResult first =
                svc.analyze(zhangsanSession(), zhangsanId, j01Id, null);
        CompetitivenessService.CompetitivenessResult second =
                svc.analyze(zhangsanSession(), zhangsanId, j01Id, null);

        assertEquals(first.score(), second.score(), 1e-9, "固定种子:两次分析同分");
        assertEquals(first.percentile().value(), second.percentile().value(), 1e-9);
        assertEquals(first.percentile().sampleSize(), second.percentile().sampleSize());
        assertEquals(first.percentile().insufficient(), second.percentile().insufficient());
        assertEquals(first.demoPeerCount(), second.demoPeerCount());
        assertEquals(first.syntheticPeerCount(), second.syntheticPeerCount());

        assertEquals("Java 后端开发实习生", first.jobTitle());
        assertTrue(first.score() > 0 && first.score() <= 100, "综合分在 (0,100]");
        assertEquals(6, first.dimensionValues().size(), "六维雷达值");
        for (double dim : first.dimensionValues()) {
            assertTrue(dim >= 0 && dim <= 1, "六维归一值在 [0,1]");
        }
        assertEquals(8.0 / 8.5, first.dimensionValues().get(0), 1e-9,
                "目标岗位覆盖与推荐引擎同口径(张三 J01 = 8/8.5)");
        assertEquals(19.0 / 35.0, first.dimensionValues().get(1), 1e-9,
                "技能等级 = 平均等级 19/7 ÷ 5");
        assertEquals(2.0 / 3.0, first.dimensionValues().get(2), 1e-9,
                "张三 2 个项目 role/techStack/description 全非空 → 2 个完整项目"
                        + "(口径同匹配引擎,D-02 统一)");
        assertEquals(1.0, first.dimensionValues().get(3), 1e-9, "张三有实习经历");
        assertEquals(1.0, first.dimensionValues().get(4), 1e-9, "张三 2 张证书 → 封顶归一");

        assertEquals(3, first.demoPeerCount(), "张三本人不入池,演示同伴 3 名");
        assertEquals(PeerPool.SYNTHETIC_COUNT, first.syntheticPeerCount());
        assertEquals(124, first.percentile().sampleSize(),
                "N = 3 演示 + 120 合成 + 1 本人");
        assertFalse(first.percentile().insufficient());

        assertTrue(first.gaps().size() >= 1, "张三至少有一维低于同伴中位数");
        assertTrue(first.suggestions().size() >= 1 && first.suggestions().size() <= 3,
                "建议 1-3 条");
        assertTrue(first.suggestions().stream().anyMatch(s -> s.contains("Redis")),
                "Redis 2 级未达 J01 要求 3 级 → 与目标岗位差距联动建议");
    }

    @Test
    @DisplayName("空画像学生本人分析:范围/样本量 125/无审计")
    void emptyProfileOwnAnalyzeRange() {
        CompetitivenessService svc = service();
        long before = DbFixture.count("audit_logs",
                "WHERE action = 'COMPETITIVENESS_ACCESS' AND user_id = " + studentUser);

        CompetitivenessService.CompetitivenessResult result =
                svc.analyze(studentSession(), studentId, j01Id, null);

        assertTrue(result.score() >= 0 && result.score() <= 100, "综合分在 [0,100]");
        assertEquals(6, result.dimensionValues().size());
        for (double dim : result.dimensionValues()) {
            assertTrue(dim >= 0 && dim <= 1);
        }
        assertEquals(4, result.demoPeerCount(), "四名演示学生全部入池(本人是测试学生)");
        assertEquals(PeerPool.SYNTHETIC_COUNT, result.syntheticPeerCount());
        assertEquals(125, result.percentile().sampleSize(), "N = 4 + 120 + 1");
        assertTrue(result.suggestions().size() >= 1 && result.suggestions().size() <= 3);
        assertEquals(before, DbFixture.count("audit_logs",
                        "WHERE action = 'COMPETITIVENESS_ACCESS' AND user_id = " + studentUser),
                "学生本人分析不写审计");
    }

    @Test
    @DisplayName("D-02 回归:项目质量口径同匹配引擎(role+techStack+description 全非空即完整)")
    void projectQualityCriterionMatchesEngine() {
        long projUser = DbFixture.insertTestUser("t-d02stu", Role.STUDENT, "口径生");
        long projId = DbFixture.insertTestStudent(projUser, "202442339401",
                "口径生", true);
        insertTestProject(projId);

        CompetitivenessService svc = service();
        CompetitivenessService.CompetitivenessResult result =
                svc.analyze(new Session(projUser, "t-d02stu", Role.STUDENT, "口径生"),
                        projId, j01Id, null);

        assertEquals(1.0 / 3.0, result.dimensionValues().get(2), 1e-9,
                "项目描述无动作/数字/结果但 role/techStack/description 全非空 →"
                        + " 引擎口径完整 1 个 → 项目质量 = 1/3(修复前误用简历诊断口径得 0)");
    }

    // ------------------------------------------------------------ 集成:筛选与样本量

    @Test
    @DisplayName("专业筛选收窄样本:期望数按同种子池复算(N = 演示 + 合成 + 1)")
    void filterMajorNarrowsPool() {
        CompetitivenessService svc = service();
        CompetitivenessService.PeerFilter filter =
                new CompetitivenessService.PeerFilter(csMajorId, null, null);
        CompetitivenessService.CompetitivenessResult result =
                svc.analyze(zhangsanSession(), zhangsanId, j01Id, filter);

        long expectedSynthetic = regeneratePool().stream()
                .filter(p -> csMajorId == p.majorId()).count();
        long expectedDemo = DbFixture.queryLong(
                "SELECT COUNT(*) FROM students WHERE student_no IN"
                        + " ('202442330102','202442330103','202442330104')"
                        + " AND major_id = " + csMajorId);
        assertEquals(1, expectedDemo, "4 名演示学生中计科的非本人 → 王五 1 名");

        assertEquals(expectedDemo, result.demoPeerCount(), "演示同伴按专业筛选");
        assertEquals(expectedSynthetic, result.syntheticPeerCount(),
                "合成同伴按专业筛选(与同种子复算一致)");
        assertEquals(expectedDemo + expectedSynthetic + 1, result.percentile().sampleSize(),
                "N = 命中演示 + 命中合成 + 1 本人");
        assertFalse(result.percentile().insufficient());
    }

    @Test
    @DisplayName("多条件筛选后样本不足:N < 10 标记「样本不足」")
    void filterGradeInsufficientSample() {
        CompetitivenessService svc = service();
        CompetitivenessService.PeerFilter filter =
                new CompetitivenessService.PeerFilter(csMajorId, backendCategoryId, "2022级");
        CompetitivenessService.CompetitivenessResult result =
                svc.analyze(zhangsanSession(), zhangsanId, j01Id, filter);

        long expectedSynthetic = regeneratePool().stream()
                .filter(p -> csMajorId == p.majorId()
                        && backendCategoryId == p.directionId()
                        && "2022级".equals(p.grade()))
                .count();
        assertEquals(0, result.demoPeerCount(), "演示学生均为 2024 级 → 0 名命中");
        assertEquals(expectedSynthetic, result.syntheticPeerCount());
        assertEquals(expectedSynthetic + 1, result.percentile().sampleSize());
        assertTrue(result.percentile().sampleSize() < 10, "筛选后样本量 < 10");
        assertTrue(result.percentile().insufficient(), "标记样本不足,仅供参考");
    }

    // ------------------------------------------------------------ 集成:权限与审计

    @Test
    @DisplayName("老师(share=1)只读分析:成功并写 COMPETITIVENESS_ACCESS 审计")
    void advisorReadAllowedAndAudited() {
        CompetitivenessService svc = service();
        long before = DbFixture.count("audit_logs",
                "WHERE action = 'COMPETITIVENESS_ACCESS' AND user_id = " + teacherUser);

        CompetitivenessService.CompetitivenessResult result =
                svc.analyze(teacherSession(), zhangsanId, j01Id, null);

        assertTrue(result.score() >= 0 && result.score() <= 100, "老师只读分析成功");
        assertEquals(before + 1, DbFixture.count("audit_logs",
                        "WHERE action = 'COMPETITIVENESS_ACCESS' AND user_id = " + teacherUser),
                "老师分析写一条审计");
        String detail = DbFixture.queryString(
                "SELECT detail FROM audit_logs WHERE action = 'COMPETITIVENESS_ACCESS'"
                        + " AND user_id = " + teacherUser + " ORDER BY id DESC LIMIT 1");
        Map<String, Object> map = JsonUtils.readMap(detail);
        assertEquals("ANALYZE", map.get("action"), "detail.action=ANALYZE");
        assertEquals("ADVISOR", map.get("operatorRole"), "操作者角色进 detail");
        assertEquals(zhangsanId, ((Number) map.get("studentId")).longValue(),
                "目标学生进 detail");
        assertEquals(j01Id, ((Number) map.get("targetJobId")).longValue(),
                "目标岗位进 detail");
    }

    @Test
    @DisplayName("老师(share=0)分析 AUTH-005,不写审计")
    void advisorWithoutShareRejected() {
        CompetitivenessService svc = service();
        long before = DbFixture.count("audit_logs",
                "WHERE action = 'COMPETITIVENESS_ACCESS' AND user_id = " + teacherUser);

        AuthorizationException ex = assertThrows(AuthorizationException.class,
                () -> svc.analyze(teacherSession(), wangwuId, j01Id, null),
                "未授权老师不能分析该学生");
        assertEquals("AUTH-005", ex.getErrorCode());
        assertEquals(before, DbFixture.count("audit_logs",
                        "WHERE action = 'COMPETITIVENESS_ACCESS' AND user_id = " + teacherUser),
                "拒绝路径不写审计");
    }

    @Test
    @DisplayName("管理员放行并写审计;学生看他人 AUTH-005 不写审计")
    void adminAuditedAndStudentOtherRejected() {
        CompetitivenessService svc = service();
        long adminBefore = DbFixture.count("audit_logs",
                "WHERE action = 'COMPETITIVENESS_ACCESS' AND user_id = " + adminUser);
        long studentBefore = DbFixture.count("audit_logs",
                "WHERE action = 'COMPETITIVENESS_ACCESS' AND user_id = " + studentUser);

        CompetitivenessService.CompetitivenessResult byAdmin =
                svc.analyze(adminSession(), zhangsanId, j01Id, null);
        assertTrue(byAdmin.score() >= 0 && byAdmin.score() <= 100, "管理员可代看");
        assertEquals(adminBefore + 1, DbFixture.count("audit_logs",
                        "WHERE action = 'COMPETITIVENESS_ACCESS' AND user_id = " + adminUser),
                "管理员分析写一条审计");
        String detail = DbFixture.queryString(
                "SELECT detail FROM audit_logs WHERE action = 'COMPETITIVENESS_ACCESS'"
                        + " AND user_id = " + adminUser + " ORDER BY id DESC LIMIT 1");
        assertEquals("ANALYZE", JsonUtils.readMap(detail).get("action"));

        AuthorizationException ex = assertThrows(AuthorizationException.class,
                () -> svc.analyze(studentSession(), zhangsanId, j01Id, null),
                "学生不能分析他人");
        assertEquals("AUTH-005", ex.getErrorCode());
        assertEquals(studentBefore, DbFixture.count("audit_logs",
                        "WHERE action = 'COMPETITIVENESS_ACCESS' AND user_id = " + studentUser),
                "拒绝路径不写审计");
    }

    // ------------------------------------------------------------ 集成:校验与措辞

    @Test
    @DisplayName("岗位必须存在且已发布;学生档案不存在 AUTH-005")
    void jobAndStudentValidation() {
        CompetitivenessService svc = service();
        assertThrows(ValidationException.class,
                () -> svc.analyze(zhangsanSession(), zhangsanId, 999_999_999L, null),
                "岗位不存在");
        long draftJobId = insertDraftTestJob("t-comp-draft");
        ValidationException draft = assertThrows(ValidationException.class,
                () -> svc.analyze(zhangsanSession(), zhangsanId, draftJobId, null),
                "DRAFT 岗位不能分析");
        assertTrue(draft.getMessage().contains("未发布"), "文案提示未发布");

        AuthorizationException missingStudent = assertThrows(AuthorizationException.class,
                () -> svc.analyze(adminSession(), 999_999_998L, j01Id, null),
                "学生档案不存在时数据级校验先拒绝");
        assertEquals("AUTH-005", missingStudent.getErrorCode());
    }

    @Test
    @DisplayName("措辞检查:优势=「超过 X%」,差距=「提升空间」,无负向人身比较")
    void wordingPositiveNoPersonalComparison() {
        CompetitivenessService svc = service();
        List<String> all = new ArrayList<>();
        for (CompetitivenessService.CompetitivenessResult result : List.of(
                svc.analyze(zhangsanSession(), zhangsanId, j01Id, null),
                svc.analyze(studentSession(), studentId, j01Id, null))) {
            all.addAll(result.advantages());
            all.addAll(result.gaps());
            all.addAll(result.suggestions());
            for (String advantage : result.advantages()) {
                assertTrue(advantage.contains("超过"), "优势措辞:超过 X% 的模拟同伴");
            }
            for (String gap : result.gaps()) {
                assertTrue(gap.contains("提升空间"), "差距措辞:提升空间(不做人身比较)");
            }
        }
        assertFalse(all.isEmpty(), "两名学生至少产出若干条文案");
        for (String text : all) {
            assertFalse(text.contains("击败"), "不用「击败」");
            assertFalse(text.contains("碾压"), "不用「碾压」");
            assertFalse(text.contains("太差"), "不用「太差」");
            assertFalse(text.contains("不合格"), "不用「不合格」");
            assertFalse(text.contains("落后"), "不用「落后」");
            assertFalse(text.contains("糟糕"), "不用「糟糕」");
        }
    }

    // ------------------------------------------------------------ 夹具助手

    private static CompetitivenessService service() {
        ConnectionManager m = DbFixture.manager();
        return new CompetitivenessService(
                new AccessService(new UserDao(m), new StudentDao(m)),
                new TransactionManager(m),
                new StudentDao(m), new MajorDao(m), new StudentSkillDao(m),
                new ProjectDao(m), new ExperienceDao(m), new CertificateDao(m),
                new CareerPreferenceDao(m), new JobDao(m), new JobSkillDao(m),
                new JobMajorDao(m), new JobCategoryDao(m), new AuditLogDao(m));
    }

    private static Session zhangsanSession() {
        return new Session(zhangsanUser, "student01", Role.STUDENT, "张三");
    }

    private static Session studentSession() {
        return new Session(studentUser, "t-cstu", Role.STUDENT, "测竞生");
    }

    private static Session teacherSession() {
        return new Session(teacherUser, "t-ctea", Role.ADVISOR, "测竞师");
    }

    private static Session adminSession() {
        return new Session(adminUser, "t-cadm", Role.ADMIN, "测竞管");
    }

    /** 同种子重复合成同伴池(与服务内部生成路径完全一致)。 */
    private static List<PeerPool.Peer> regeneratePool() {
        ConnectionManager m = DbFixture.manager();
        return PeerPool.syntheticPeers(new MajorDao(m).list(),
                new JobCategoryDao(m).list());
    }

    /** 张三真实画像(与推荐口径一致)。 */
    private static StudentProfile zhangsanProfile(ConnectionManager m) {
        var student = new StudentDao(m).findById(zhangsanId).orElseThrow();
        var major = student.majorId() == null
                ? null : new MajorDao(m).findById(student.majorId()).orElse(null);
        return new StudentProfile(student, major,
                new StudentSkillDao(m).listByStudent(zhangsanId),
                new ProjectDao(m).listByStudent(zhangsanId),
                new ExperienceDao(m).listByStudent(zhangsanId),
                new CertificateDao(m).listByStudent(zhangsanId),
                new CareerPreferenceDao(m).findByStudent(zhangsanId).orElse(null));
    }

    private static JobSkill jobSkill(long skillId, int minLevel, String weight) {
        return new JobSkill(1L, skillId, "测试技能", RequirementType.REQUIRED,
                minLevel, new BigDecimal(weight));
    }

    /** 直插一段引擎口径完整项目(role/techStack/description 全非空,描述无量化数字)。 */
    private static void insertTestProject(long studentId) {
        DbFixture.manager().withConn(conn -> {
            DbFixture.guard(conn);
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO student_projects (student_id, name, role, tech_stack,"
                            + " description, start_date, end_date)"
                            + " VALUES (?, 'D-02 口径项目', '后端开发', 'Java',"
                            + " '负责模块联调与课程作品整理', '2026-03-01', '2026-06-30')")) {
                ps.setLong(1, studentId);
                ps.executeUpdate();
            }
            return null;
        });
    }

    /** 测试草稿岗位(t-comp- 前缀,@AfterAll 清理)。 */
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
                            + " 'BACHELOR', 2026, 2028, 't-comp 岗位描述(测试自建)',"
                            + " 't-comp 职责描述(测试自建)', 'INTERNSHIP', 'ONSITE',"
                            + " 'DRAFT', 't-comp')",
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
                st.executeUpdate("DELETE FROM jobs WHERE title LIKE 't-comp-%'");
                return null;
            }
        });
    }
}