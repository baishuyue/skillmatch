package com.dgut.skillmatch.service;

import com.dgut.skillmatch.DbFixture;
import com.dgut.skillmatch.config.AppConfig;
import com.dgut.skillmatch.database.ConnectionManager;
import com.dgut.skillmatch.database.TransactionManager;
import com.dgut.skillmatch.exception.BusinessException;
import com.dgut.skillmatch.graph.GraphLoader;
import com.dgut.skillmatch.graph.SkillGraph;
import com.dgut.skillmatch.model.JobStatus;
import com.dgut.skillmatch.model.MatchDetail;
import com.dgut.skillmatch.model.MatchInsights;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.exception.AuthorizationException;
import com.dgut.skillmatch.exception.AuthenticationException;
import com.dgut.skillmatch.recommendation.RecommendationPolicy;
import com.dgut.skillmatch.recommendation.SkillEvidence;
import com.dgut.skillmatch.repository.AuditLogDao;
import com.dgut.skillmatch.recommendation.IntentShortlist;
import com.dgut.skillmatch.recommendation.RequirementAudit;
import com.dgut.skillmatch.repository.CareerPreferenceDao;
import com.dgut.skillmatch.repository.CertificateDao;
import com.dgut.skillmatch.repository.ExperienceDao;
import com.dgut.skillmatch.repository.JobCategoryDao;
import com.dgut.skillmatch.repository.JobDao;
import com.dgut.skillmatch.repository.JobMajorDao;
import com.dgut.skillmatch.repository.JobSkillDao;
import com.dgut.skillmatch.repository.MajorDao;
import com.dgut.skillmatch.repository.MatchResultDao;
import com.dgut.skillmatch.repository.ProjectDao;
import com.dgut.skillmatch.repository.RecommendationRunDao;
import com.dgut.skillmatch.repository.StudentDao;
import com.dgut.skillmatch.repository.StudentSkillDao;
import com.dgut.skillmatch.repository.UserDao;
import com.dgut.skillmatch.util.JsonUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P9 §3.4 服务层集成用例:2.0 / 2.1 / 3.0 三版本各生成一次 ——
 * 版本号落库(recommendation_runs.algorithm_version)、rank_no = 1..N 的最终展示序、
 * explanation 的 enhance 键解析为 {@link MatchInsights}(UI 不解析 JSON)、
 * 管理员单次覆盖不影响全局策略、未知版本 IllegalArgumentException、
 * 老师/管理员代生成审计 detail 记录版本(回退另记请求版本与原因)。
 * 另含:v2.1/v3.0 四名演示学生 Top-1 不变(J01/J03/J01/J04)、
 * G-07 图谱不可用整体回退 2.0(分数与排序逐位一致)、
 * 空画像 BIZ-007 保护与版本无关、公平性红线上限(姓名/学号不影响排序;
 * 库表本无性别/年龄/民族/籍贯/学校特征列,排序输入只有画像技能/偏好/经历)。
 *
 * <p>演示学生运行与 EV-01/EV-02 同口径:预期写入,不做清理(历史行不动);
 * 夹具学生(t- 前缀)在 @BeforeAll/@AfterAll 统一清理。
 */
class RecommendationVersionIntegrationTest {

    /** 种子岗位 id(与 skillmatch_test 库 jobs 表一致,同 Ev02 口径)。 */
    private static final long J01 = 1, J03 = 3, J04 = 4;

    /** 种子演示学生(student01 张三 / student02 李四 / student03 王五 / student04 赵六)。 */
    private static final List<String> DEMO_USERNAMES =
            List.of("student01", "student02", "student03", "student04");

    private record DemoStudent(long userId, String username, String realName, long studentId) {
    }

    private static List<DemoStudent> demos;

    @BeforeAll
    static void setUp() {
        DbFixture.wipeTestRows();
        demos = loadDemoStudents();
    }

    @AfterAll
    static void tearDown() {
        DbFixture.wipeTestRows();
    }

    // ------------------------------------------------------------ 用例

    @Test
    @DisplayName("条件证据与 v3 入榜结果同存，查看排序不改运行与历史")
    void requirementsRoundTripAndViewIsReadOnly() {
        var service = service();
        var student = demo("student01");
        var session = studentSession(student);
        var run = service.generate(session, student.studentId());
        assertFalse(run.results().isEmpty());
        var checks = run.results().stream().collect(Collectors.toMap(MatchDetail::jobId,
                d -> RequirementAudit.read(d).orElseThrow()));
        var intents = run.results().stream().collect(Collectors.toMap(MatchDetail::jobId,
                d -> IntentShortlist.read(d).orElseThrow()));
        var grouped = IntentShortlist.partition(run.results(), d -> checks.get(d.jobId()), d -> intents.get(d.jobId()));
        assertEquals(run.results().size(), grouped.focus().size() + grouped.review().size()
                + grouped.other().size() + grouped.conflict().size());
        var sorted = RequirementAudit.prioritize(run.results(), d -> checks.get(d.jobId()));
        assertEquals(run.results().size(), sorted.size());
        assertEquals(run.results(), service.getRunResults(session, run.runId()));
        for (var row : run.results()) {
            var check = checks.get(row.jobId());
            var job = new JobSkillDao(DbFixture.manager()).listByJobIds(List.of(row.jobId()));
            long required = job.stream().filter(s -> s.importance() == com.dgut.skillmatch.model.RequirementType.REQUIRED).count();
            assertEquals(required, check.required().size());
            assertEquals(row.jobId(), check.jobId());
        }
    }

    @Test
    @DisplayName("推荐候选单次读取：已发布过滤、字段和顺序与逐条加载完全一致")
    void singleQueryPreservesPublishedSnapshot() {
        JobDao dao = new JobDao(DbFixture.manager());
        var oldOrder = dao.listAllForAdmin().stream()
                .filter(summary -> summary.status() == JobStatus.PUBLISHED)
                .map(summary -> dao.findById(summary.id()).orElseThrow()).toList();
        var current = dao.listPublishedForMatching();
        assertFalse(current.isEmpty());
        assertEquals(oldOrder, current);
        assertTrue(current.stream().allMatch(job -> job.status() == JobStatus.PUBLISHED));
    }

    @Test
    @DisplayName("三版本各生成一次:2.0 落 2.0 / 2.1 落 2.1 / 3.0 实算落 3.0(回退口径见 G-07 用例)")
    void threeVersionsEachGenerateOnce() {
        RecommendationService service = service();
        DemoStudent zhang = demo("student01");
        Session session = DbFixture.algorithmAdmin();

        // ---- v2.0:run 落 2.0,Top-1 J01,explanation 无 enhance 键(纯 2.0 逐位兼容)
        RecommendationService.GenerationResult v20 =
                service.generate(session, zhang.studentId(), "2.0");
        assertEquals("2.0", v20.algorithmVersion(), "run 落实际生效版本 2.0");
        assertEquals("2.0", DbFixture.queryString("SELECT algorithm_version"
                        + " FROM recommendation_runs WHERE id = " + v20.runId()),
                "DB 行 algorithm_version = 2.0");
        assertEquals(J01, v20.results().get(0).jobId(), "张三 Top-1 = J01(v2.0 金标)");
        assertRankNoMatchesDisplayOrder(v20);
        MatchInsights plain = v20.results().get(0).insights();
        assertNotNull(plain, "2.0 历史口径解析为空洞察(永不为 null)");
        assertNull(plain.effectiveVersion(), "纯 2.0 运行无 enhance 键 → effectiveVersion 为空");
        assertNull(plain.mmrApplied(), "2.0 历史行无 MMR 信息");
        assertFalse(JsonUtils.readMap(v20.results().get(0).explanationJson())
                        .containsKey("enhance"),
                "2.0 纯运行的 explanation 保持原键集(不加 enhance,G-07 逐位兼容)");

        // ---- v2.1:run 落 2.1,Top-1 不变,enhance 解析出 mmr / 反事实
        RecommendationService.GenerationResult v21 =
                service.generate(session, zhang.studentId(), "2.1");
        assertEquals("2.1", DbFixture.queryString("SELECT algorithm_version"
                        + " FROM recommendation_runs WHERE id = " + v21.runId()),
                "DB 行 algorithm_version = 2.1");
        assertEquals(J01, v21.results().get(0).jobId(),
                "2.1 Top-1 不变(缺口惩罚不换向、MMR 首轮取分数第一)");
        assertRankNoMatchesDisplayOrder(v21);
        MatchInsights insights = v21.results().get(0).insights();
        assertEquals("2.1", insights.effectiveVersion(), "enhance 记录实际生效 2.1");
        assertNull(insights.fallbackReason(), "未回退时 fallbackReason 为空");
        assertEquals(Boolean.TRUE, insights.mmrApplied(),
                "已发布岗位 ≥ 2 个 → MMR 生效(applied = true)");
        assertEquals(Integer.valueOf(1), insights.rankBeforeMmr(),
                "Top-1 的 MMR 前名次 = 1(重排不动 Top-1)");
        assertNotNull(insights.counterfactuals(), "反事实列表非 null(可为空)");
        for (MatchInsights.CounterfactualItem item : insights.counterfactuals()) {
            assertTrue(item.delta() > 0.0, "反事实条目只含正增益: " + item);
        }
        assertTrue(JsonUtils.readMap(v21.results().get(0).explanationJson())
                        .containsKey("enhance"),
                "2.1 的 explanation 带 enhance 键(原键不动,追加 enhance)");

        // ---- v3.0:图谱就绪实算 → run 落 3.0,Top-1 不变,enhance 解析图谱/路径/反事实
        RecommendationService.GenerationResult v30 =
                service.generate(session, zhang.studentId(), "3.0");
        assertEquals("3.0", DbFixture.queryString("SELECT algorithm_version"
                        + " FROM recommendation_runs WHERE id = " + v30.runId()),
                "图谱就绪 → run 落实际生效版本 3.0(P9 §3.1 #4)");
        assertEquals(J01, v30.results().get(0).jobId(),
                "张三 v3.0 Top-1 = J01(三版本 Top-1 不变,引擎金标 G-01)");
        assertRankNoMatchesDisplayOrder(v30);
        MatchInsights graphInsights = v30.results().get(0).insights();
        assertEquals("3.0", graphInsights.effectiveVersion(), "enhance 记录实际生效 3.0");
        assertEquals("3.0", graphInsights.requestedVersion(), "enhance 记录请求版本 3.0");
        assertNull(graphInsights.fallbackReason(), "实算未回退 → fallbackReason 为空");
        assertNotNull(graphInsights.graphCoverage(), "enhance.graph.coverage 解析非空");
        assertTrue(graphInsights.graphCoverage() >= 0.0
                        && graphInsights.graphCoverage() <= 1.0,
                "图谱覆盖率在 [0,1](张三 J01 实测 0.7442)");
        assertNotNull(graphInsights.graphConfidence(), "enhance.graph.confidence 解析非空");
        assertTrue(graphInsights.graphPaths().size() <= 3, "路径证据 ≤ 差距技能前 3 条");
        for (MatchInsights.CounterfactualItem item : graphInsights.counterfactuals()) {
            assertTrue(item.delta() > 0.0, "v3.0 反事实条目只含正增益: " + item);
        }
        for (MatchInsights.PathStep step : graphInsights.learningPath()) {
            assertTrue(step.skill() != null && !step.skill().isBlank(),
                    "学习路径步骤有技能名: " + step);
            assertTrue(step.hours() != null && step.hours() >= 1,
                    "学习路径步骤有预计工时: " + step);
        }
        assertTrue(JsonUtils.readMap(v30.results().get(0).explanationJson())
                        .containsKey("enhance"),
                "3.0 的 explanation 带 enhance 键(原键不动,追加 enhance)");
    }

    @Test
    @DisplayName("管理员单次覆盖 2.1 后，学生默认仍走 E1，实际综合评分为 3.0")
    void adminOverrideDoesNotChangeGlobalPolicy() {
        RecommendationService service = service();
        long userId = DbFixture.insertTestUser("t-algver", Role.STUDENT, "版本甲");
        long studentId = DbFixture.insertTestStudent(userId, "2024P9V001", "版本甲", true);
        DbFixture.insertTestStudentSkill(studentId, 1, 3);
        DbFixture.insertTestStudentSkill(studentId, 24, 3);
        Session session = new Session(userId, "t-algver", Role.STUDENT, "版本甲");

        RecommendationService.GenerationResult overridden =
                service.generate(DbFixture.algorithmAdmin(), studentId, "2.1");
        assertEquals("2.1", overridden.algorithmVersion(), "单次覆盖生效(2.1)");
        assertEquals("2.1", DbFixture.queryString("SELECT algorithm_version"
                        + " FROM recommendation_runs WHERE id = " + overridden.runId()),
                "覆盖运行落 2.1");

        RecommendationService.GenerationResult next = service.generate(session, studentId);
        assertEquals("3.0", DbFixture.queryString("SELECT algorithm_version"
                        + " FROM recommendation_runs WHERE id = " + next.runId()),
                "覆盖只作用于当次;之后默认生成仍为配置默认 3.0(预注册闸门结论)");
        assertEquals("3.0", AppConfig.load().algorithmVersion(),
                "app.properties 的 recommendation.algorithm_version 默认 3.0(逐次重读)");
    }

    @Test
    @DisplayName("未知版本(含 9.9/v2 等未支持值)→ IllegalArgumentException,列出可选值")
    void illegalVersionRejectedWithValidValues() {
        RecommendationService service = service();
        DemoStudent zhang = demo("student01");
        Session session = DbFixture.algorithmAdmin();
        for (String bad : new String[]{"9.9", "v2", ""}) {
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                    () -> service.generate(session, zhang.studentId(), bad),
                    "未知版本应拒绝: " + bad);
            for (String valid : AlgorithmVersionRef.SUPPORTED) {
                assertTrue(e.getMessage().contains(valid),
                        "报错应列出可选值 " + valid + ",实际: " + e.getMessage());
            }
        }
        // 大小写与首尾空格的宽容口径(单次覆盖入参)
        assertEquals("2.1", service.generate(session, zhang.studentId(), " 2.1 ")
                .algorithmVersion(), "入参宽容:忽略大小写与首尾空格");
    }

    @Test
    @DisplayName("管理员代生成审计:detail 记实际版本(3.0 回退另记请求版本与原因见 G-07 用例)")
    void auditRecordsEffectiveVersion() {
        RecommendationService service = service();
        long adminId = DbFixture.insertTestUser("t-algadmin", Role.ADMIN, "版本管理员");
        DemoStudent zhang = demo("student01");
        Session admin = new Session(adminId, "t-algadmin", Role.ADMIN, "版本管理员");

        RecommendationService.GenerationResult v21 =
                service.generate(admin, zhang.studentId(), "2.1");
        assertEquals("2.1", v21.algorithmVersion(), "管理员可代生成(ADMIN 放行)");
        Map<String, Object> detail = latestAudit(adminId, zhang.studentId());
        assertEquals("2.1", String.valueOf(detail.get("algorithmVersion")),
                "审计 detail 记录实际生效版本");
        assertEquals("GENERATE_RECOMMENDATION", String.valueOf(detail.get("action")));
        assertFalse(detail.containsKey("fallbackReason"), "未回退不记 fallbackReason");

        RecommendationService.GenerationResult v30 =
                service.generate(admin, zhang.studentId(), "3.0");
        assertEquals("3.0", v30.algorithmVersion(), "管理员代生成 3.0 图谱实算生效");
        Map<String, Object> detail30 = latestAudit(adminId, zhang.studentId());
        assertEquals("3.0", String.valueOf(detail30.get("algorithmVersion")),
                "审计 detail 记录实际生效版本 3.0");
        assertFalse(detail30.containsKey("fallbackReason"), "3.0 实算未回退不记 fallbackReason");
    }

    @Test
    @DisplayName("G-07 图谱不可用回退:清空 skill_relations → 3.0 回退 2.0 逐位一致,审计记回退")
    void graphUnavailableFallsBackToV20BitIdentical() {
        RecommendationService service = service();
        DemoStudent zhang = demo("student01");
        long adminId = DbFixture.insertTestUser("t-algg07", Role.ADMIN, "图谱管理员");
        Session admin = new Session(adminId, "t-algg07", Role.ADMIN, "图谱管理员");

        // 基线:删除前先跑一次纯 2.0(v2.0 分数与图谱无关,两边可比)
        RecommendationService.GenerationResult baseline =
                service.generate(admin, zhang.studentId(), "2.0");
        List<Relation> relations = snapshotSkillRelations();
        try {
            deleteSkillRelations();
            RecommendationService.GenerationResult fallback =
                    service.generate(admin, zhang.studentId(), "3.0");
            assertEquals("2.0", DbFixture.queryString("SELECT algorithm_version"
                            + " FROM recommendation_runs WHERE id = " + fallback.runId()),
                    "3.0 图谱不可用(边数 0 低于就绪下限)→ run 落实际生效版本 2.0");
            List<Long> baseJobs = baseline.results().stream().map(MatchDetail::jobId).toList();
            List<Long> fbJobs = fallback.results().stream().map(MatchDetail::jobId).toList();
            assertEquals(baseJobs, fbJobs, "回退运行的岗位序与纯 2.0 一致(G-07)");
            assertEquals(baseline.results().size(), fallback.results().size(), "条数一致");
            for (int i = 0; i < baseJobs.size(); i++) {
                assertEquals(0, baseline.results().get(i).totalScore()
                                .compareTo(fallback.results().get(i).totalScore()),
                        "G-07 回退分数逐位一致(第 " + (i + 1) + " 位)");
                assertEquals(0, baseline.results().get(i).confidence()
                                .compareTo(fallback.results().get(i).confidence()),
                        "G-07 回退置信度逐位一致(第 " + (i + 1) + " 位)");
            }
            MatchInsights fallbackInsights = fallback.results().get(0).insights();
            assertEquals("2.0", fallbackInsights.effectiveVersion(),
                    "enhance 记录实际生效 2.0");
            assertEquals("3.0", fallbackInsights.requestedVersion(),
                    "enhance 记录请求版本 3.0");
            assertEquals(SkillGraph.REASON_NOT_READY, fallbackInsights.fallbackReason(),
                    "回退原因 = 图谱未就绪(就绪下限:节点 20 / 边 20 / 先修 5 / 相关 5)");
            assertNull(fallbackInsights.graphCoverage(),
                    "回退行走纯 v2.0 口径,无图谱数据");
            Map<String, Object> fallbackDetail = latestAudit(adminId, zhang.studentId());
            assertEquals("2.0", String.valueOf(fallbackDetail.get("algorithmVersion")),
                    "回退后审计 detail 记实际版本 2.0");
            assertEquals("3.0", String.valueOf(fallbackDetail.get("requestedVersion")),
                    "回退时审计另记请求版本");
            assertEquals(SkillGraph.REASON_NOT_READY,
                    String.valueOf(fallbackDetail.get("fallbackReason")),
                    "回退原因口径与 enhance 一致");
        } finally {
            restoreSkillRelations(relations);
        }
        assertTrue(GraphLoader.load(DbFixture.manager()).ready(),
                "关系行按快照回填后,图谱重新就绪");
    }

    @Test
    @DisplayName("四名演示学生 v2.1/v3.0 Top-1 不变(J01/J03/J01/J04);v3.0 图谱实算")
    void demoStudentsKeepTopOneUnderV21() {
        RecommendationService service = service();
        long[] expectedTopJobs = {J01, J03, J01, J04};
        for (int i = 0; i < demos.size(); i++) {
            DemoStudent demo = demos.get(i);
            Session session = DbFixture.algorithmAdmin();
            RecommendationService.GenerationResult v21 =
                    service.generate(session, demo.studentId(), "2.1");
            RecommendationService.GenerationResult v30 =
                    service.generate(session, demo.studentId(), "3.0");
            assertEquals(expectedTopJobs[i], v21.results().get(0).jobId(),
                    demo.realName() + " v2.1 Top-1 不变(P9 §3.2 验收)");
            assertEquals(expectedTopJobs[i], v30.results().get(0).jobId(),
                    demo.realName() + " v3.0(图谱实算)Top-1 与金标一致(引擎金标 G-01..G-04)");
            // 实测证据(控制台,P9 金标对照表数据源):2.1/3.0 Top-1 总分/置信度
            MatchDetail top21 = v21.results().get(0);
            MatchDetail top30 = v30.results().get(0);
            System.out.println("P9 金标实测: " + demo.username() + " " + demo.realName()
                    + " | v2.1 Top-1 J" + top21.jobId() + " " + top21.jobTitle()
                    + " 总分 " + top21.totalScore().toPlainString()
                    + " 置信度 " + top21.confidence().toPlainString()
                    + " | v3.0(图谱实算)J" + top30.jobId()
                    + " 总分 " + top30.totalScore().toPlainString()
                    + " 置信度 " + top30.confidence().toPlainString());
        }
    }

    @Test
    @DisplayName("空画像 BIZ-007 保护与版本无关:三版本都被引导先完善画像")
    void emptyProfileStillBlockedPerVersion() {
        RecommendationService service = service();
        long userId = DbFixture.insertTestUser("t-algempty", Role.STUDENT, "空画像生");
        long studentId = DbFixture.insertTestStudent(userId, "2024P9E001", "空画像生", true);
        Session session = DbFixture.algorithmAdmin();
        for (String version : new String[]{"2.0", "2.1", "3.0", "4.0"}) {
            BusinessException e = assertThrows(BusinessException.class,
                    () -> service.generate(session, studentId, version),
                    "版本不影响空画像保护: " + version);
            assertEquals("BIZ-007", e.getErrorCode(),
                    "空画像(无技能/项目/实习/偏好)→ BIZ-007: " + version);
        }
    }

    @Test
    @DisplayName("公平性红线:姓名/学号不同、画像相同 → 排序与分数逐位一致")
    void nameAndStudentNoDoNotChangeRanking() {
        RecommendationService service = service();
        // 两名夹具学生:技能画像完全相同(Java/MySQL/Spring Boot/Git),只差姓名与学号。
        // 库表无性别/年龄/民族/籍贯/学校特征列(students 只有学号/姓名/专业/年级/学历/
        // 毕业年份/简介/授权),排序输入只含画像技能/偏好/经历 —— 姓名学号不进引擎。
        long u1 = DbFixture.insertTestUser("t-fair-a", Role.STUDENT, "公平甲");
        long s1 = DbFixture.insertTestStudent(u1, "2024P9F001", "公平甲", true);
        long u2 = DbFixture.insertTestUser("t-fair-b", Role.STUDENT, "公平乙");
        long s2 = DbFixture.insertTestStudent(u2, "2024P9F002", "公平乙", true);
        long[][] skills = {{1, 3}, {24, 3}, {9, 2}, {55, 3}};
        for (long[] sk : skills) {
            DbFixture.insertTestStudentSkill(s1, sk[0], (int) sk[1]);
            DbFixture.insertTestStudentSkill(s2, sk[0], (int) sk[1]);
        }
        RecommendationService.GenerationResult g1 = service.generate(
                new Session(u1, "t-fair-a", Role.STUDENT, "公平甲"), s1);
        RecommendationService.GenerationResult g2 = service.generate(
                new Session(u2, "t-fair-b", Role.STUDENT, "公平乙"), s2);
        assertEquals(g1.results().size(), g2.results().size(), "候选域相同 → 条数相同");
        List<Long> jobs1 = g1.results().stream().map(MatchDetail::jobId).toList();
        List<Long> jobs2 = g2.results().stream().map(MatchDetail::jobId).toList();
        assertEquals(jobs1, jobs2, "岗位排序逐位一致(姓名/学号不进排序键)");
        for (int i = 0; i < jobs1.size(); i++) {
            assertEquals(0, g1.results().get(i).totalScore()
                            .compareTo(g2.results().get(i).totalScore()),
                    "总分逐位一致(第 " + (i + 1) + " 位)");
            assertEquals(0, g1.results().get(i).confidence()
                            .compareTo(g2.results().get(i).confidence()),
                    "置信度逐位一致(第 " + (i + 1) + " 位)");
        }
    }

    @Test
    void nonAdminsCannotReadSelectOrSpoofEvenViaMalformedOverrides() {
        var service = service();
        var student = demo("student01");
        var me = studentSession(student);
        var teacher = new Session(DbFixture.insertTestUser("t-policy-teacher", Role.ADVISOR, "教师"),
                "t-policy-teacher", Role.ADVISOR, "教师");
        var forged = new Session(me.userId(), me.username(), Role.ADMIN, "伪造角色");
        int before = DbFixture.count("recommendation_runs", null);
        var stale = new Session(DbFixture.algorithmAdmin().userId(), "previous-admin-name", Role.ADMIN, "失效会话");
        for (var denied : List.of(me, teacher, forged, stale)) {
            assertThrows(AuthorizationException.class, () -> service.policyForAdmin(denied));
            assertThrows(AuthorizationException.class, () -> service.savePolicy(denied, "4.0"));
            for (var code : List.of("3.0", "E1", "9.9", "")) {
                assertThrows(AuthorizationException.class, () -> service.generate(denied, student.studentId(), code));
            }
        }
        var disabled = new Session(DbFixture.insertTestUser("t-policy-admin", Role.ADMIN, "管理员"),
                "t-policy-admin", Role.ADMIN, "管理员");
        DbFixture.setUserStatusRaw(disabled.userId(), com.dgut.skillmatch.model.UserStatus.DISABLED);
        assertThrows(AuthenticationException.class, () -> service.policyForAdmin(disabled));
        assertThrows(AuthenticationException.class, () -> service.savePolicy(disabled, "3.0"));
        assertThrows(AuthenticationException.class, () -> service.generate(disabled, student.studentId(), "3.0"));
        assertThrows(AuthenticationException.class, () -> service.savePolicy(null, "3.0"));
        assertEquals(before, DbFixture.count("recommendation_runs", null));
    }

    @Test
    void defaultRealEvidencePersistedSwitchAndPrivateHistory() {
        var service = service();
        var admin = DbFixture.algorithmAdmin();
        var student = demo("student01");
        var me = studentSession(student);
        long id = student.studentId();
        assertEquals(RecommendationPolicy.E1, service.policyForAdmin(admin));
        var run = service.generate(me, id);
        var expected = service.previewEvidence(me).stream().collect(Collectors.toMap(a -> a.opening().jobId(), a -> a));
        assertNull(run.algorithmVersion());
        assertNull(service.latestRun(me, id).algorithmVersion());
        assertTrue(service.listRuns(me, id).stream().allMatch(r -> r.algorithmVersion() == null));
        assertEquals(run.results(), service.getRunResults(me, run.runId()));
        var adminRows = service.getRunResults(admin, run.runId());
        assertTrue(adminRows.stream().allMatch(row -> "E1".equals(
                JsonUtils.readMap(row.explanationJson()).get("recommendationPolicy"))));
        assertTrue(service.listRuns(admin, id).stream().anyMatch(r -> r.id() == run.runId() && "3.0".equals(r.algorithmVersion())));
        int scored = 0;
        for (var row : run.results()) {
            assertEquals(row, service.getMatchDetail(me, run.runId(), row.jobId()));
            assertNull(row.insights().effectiveVersion());
            assertNull(row.insights().requestedVersion());
            assertNull(row.insights().fallbackReason());
            for (var key : List.of("effectiveVersion", "requestedVersion", "fallbackReason", "revision", "recommendationPolicy", "E1")) {
                assertFalse(row.explanationJson().contains(key));
            }
            var actual = SkillEvidence.read(row).orElseThrow();
            var reference = expected.get(row.jobId());
            assertEquals(reference.required(), actual.required());
            assertEquals(reference.unknown(), actual.unknown());
            if (reference.range().isPresent()) {
                scored++;
                assertEquals(reference.range().get().lower(), actual.lower());
                assertEquals(reference.range().get().upper(), actual.upper());
            } else {
                assertNull(actual.lower());
                assertNull(actual.upper());
            }
        }
        assertTrue(scored > 0 && scored < run.results().size(), "同时覆盖可评分、拒绝评分两种情况");
        System.out.println("E1 direct comparison: scored=" + scored + ", withheld=" + (run.results().size() - scored));
        int before = DbFixture.count("audit_logs", "WHERE action='RECOMMENDATION_POLICY_SET'");
        try {
            assertThrows(IllegalArgumentException.class, () -> service.savePolicy(admin, "E2"));
            service.savePolicy(admin, "3.0");
            assertEquals(RecommendationPolicy.GRAPH, service().policyForAdmin(admin));
            assertFalse(service.canReviewSkills(me));
            assertThrows(com.dgut.skillmatch.exception.ValidationException.class, () -> service.previewEvidence(me));
            var switched = service.generate(me, id);
            assertTrue(switched.results().stream().noneMatch(r -> SkillEvidence.read(r).isPresent()));
            assertEquals(run.results().stream().map(MatchDetail::jobId).toList(),
                    switched.results().stream().map(MatchDetail::jobId).toList());
            assertEquals(run.results().stream().map(MatchDetail::totalScore).toList(),
                    switched.results().stream().map(MatchDetail::totalScore).toList());
            assertEquals(run.results(), service.getRunResults(me, run.runId()), "已保存的技能依据不能随策略改变");
            service.savePolicy(admin, "2.1");
            var next = service().generate(me, id);
            assertNull(next.algorithmVersion());
            assertEquals("2.1", service.latestRun(admin, id).algorithmVersion());
            assertEquals(before + 2, DbFixture.count("audit_logs", "WHERE action='RECOMMENDATION_POLICY_SET'"));
        } finally {
            service.savePolicy(admin, "E1");
        }
        assertTrue(service.canReviewSkills(me));
    }

    // ------------------------------------------------------------ 断言与装配

    /** rank_no = 1..N 的最终展示序:按 rank_no 读出即返回顺序,且无 NULL 行。 */
    private static void assertRankNoMatchesDisplayOrder(
            RecommendationService.GenerationResult generation) {
        int n = generation.results().size();
        assertTrue(n >= 1, "运行结果非空(前置)");
        List<String> expected = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            expected.add((i + 1) + ":" + generation.results().get(i).jobId());
        }
        String actual = DbFixture.queryString(
                "SELECT GROUP_CONCAT(CONCAT(rank_no, ':', job_id) ORDER BY rank_no"
                        + " SEPARATOR ',') FROM match_results WHERE run_id = "
                        + generation.runId());
        assertEquals(String.join(",", expected), actual,
                "rank_no 应为 1..N 且等于最终展示序(MMR 重排后的返回顺序)");
        assertEquals(0, DbFixture.queryLong("SELECT COUNT(*) FROM match_results"
                        + " WHERE run_id = " + generation.runId() + " AND rank_no IS NULL"),
                "新写入行的 rank_no 全部非空");
        assertEquals(n, (int) DbFixture.queryLong("SELECT top_n FROM recommendation_runs"
                        + " WHERE id = " + generation.runId()), "top_n = 展示条数");
        assertTrue(generation.candidateCount() >= n,
                "candidate_count ≥ 展示条数(候选域 ⊇ 展示域)");
    }

    /** 管理员最近一条代生成审计的 detail(已按 user/action/实体过滤)。 */
    private static Map<String, Object> latestAudit(long userId, long studentId) {
        return JsonUtils.readMap(DbFixture.queryString(
                "SELECT detail FROM audit_logs WHERE user_id = " + userId
                        + " AND action = 'RECOMMENDATION_GENERATE' AND entity_id = "
                        + studentId + " ORDER BY id DESC LIMIT 1"));
    }

    // ------------------------------------------------------------ G-07 图谱回退夹具(skill_relations 快删快回)

    /** skill_relations 快照行(G-07:删除前快照、断言后按快照回填)。 */
    private record Relation(long fromSkillId, long toSkillId, String relationType,
                            double weight) {
    }

    private static List<Relation> snapshotSkillRelations() {
        return DbFixture.manager().withConn(conn -> {
            DbFixture.guard(conn);
            List<Relation> rows = new ArrayList<>();
            try (Statement st = conn.createStatement();
                 ResultSet rs = st.executeQuery("SELECT from_skill_id, to_skill_id,"
                         + " relation_type, weight FROM skill_relations")) {
                while (rs.next()) {
                    rows.add(new Relation(rs.getLong(1), rs.getLong(2),
                            rs.getString(3), rs.getDouble(4)));
                }
            }
            return rows;
        });
    }

    /** 清空 skill_relations(守门后的测试库内,G-07 制造「图谱不可用」)。 */
    private static void deleteSkillRelations() {
        DbFixture.manager().withConn(conn -> {
            DbFixture.guard(conn);
            try (Statement st = conn.createStatement()) {
                st.execute("DELETE FROM skill_relations");
            }
        });
    }

    /** 按快照回填 skill_relations(id 重排,关系三元组与权重逐行还原)。 */
    private static void restoreSkillRelations(List<Relation> relations) {
        DbFixture.manager().withConn(conn -> {
            DbFixture.guard(conn);
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO skill_relations"
                            + " (from_skill_id, to_skill_id, relation_type, weight)"
                            + " VALUES (?, ?, ?, ?)")) {
                for (Relation relation : relations) {
                    ps.setLong(1, relation.fromSkillId());
                    ps.setLong(2, relation.toSkillId());
                    ps.setString(3, relation.relationType());
                    ps.setDouble(4, relation.weight());
                    ps.addBatch();
                }
                ps.executeBatch();
            }
        });
    }

    private static RecommendationService service() {
        ConnectionManager m = DbFixture.manager();
        return new RecommendationService(
                new AccessService(new UserDao(m), new StudentDao(m)),
                new TransactionManager(m),
                AppConfig.load(),
                new StudentDao(m), new MajorDao(m), new StudentSkillDao(m),
                new ProjectDao(m), new ExperienceDao(m), new CertificateDao(m),
                new CareerPreferenceDao(m), new JobDao(m), new JobSkillDao(m),
                new JobMajorDao(m), new JobCategoryDao(m),
                new RecommendationRunDao(m), new MatchResultDao(m), new AuditLogDao(m));
    }

    private static Session studentSession(DemoStudent demo) {
        return new Session(demo.userId(), demo.username(), Role.STUDENT, demo.realName());
    }

    private static DemoStudent demo(String username) {
        return demos.stream().filter(d -> d.username().equals(username)).findFirst()
                .orElseThrow(() -> new IllegalStateException("缺少演示学生 " + username));
    }

    private static List<DemoStudent> loadDemoStudents() {
        String inList = DEMO_USERNAMES.stream()
                .map(username -> "'" + username + "'").collect(Collectors.joining(", "));
        return query("SELECT u.id, u.username, u.real_name, s.id FROM users u"
                        + " JOIN students s ON s.user_id = u.id"
                        + " WHERE u.username IN (" + inList + ") AND u.role = 'STUDENT'"
                        + " ORDER BY u.username",
                rs -> new DemoStudent(rs.getLong(1), rs.getString(2),
                        rs.getString(3), rs.getLong(4)));
    }

    /** 通用只读查询(DbFixture 连接 + guard + 逐行映射,同 EV-01 模式)。 */
    @FunctionalInterface
    private interface RowMapper<T> {
        T map(ResultSet rs) throws SQLException;
    }

    private static <T> List<T> query(String sql, RowMapper<T> mapper) {
        return DbFixture.manager().withConn(conn -> {
            DbFixture.guard(conn);
            List<T> rows = new ArrayList<>();
            try (Statement st = conn.createStatement();
                 ResultSet rs = st.executeQuery(sql)) {
                while (rs.next()) {
                    rows.add(mapper.map(rs));
                }
            }
            return rows;
        });
    }

    /** 可选版本口径引用(仅测试内常量,避免测试类依赖枚举实现)。 */
    private static final class AlgorithmVersionRef {
        static final List<String> SUPPORTED = List.of("2.0", "2.1", "3.0", "4.0");
    }
}