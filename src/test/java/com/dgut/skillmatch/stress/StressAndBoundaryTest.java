package com.dgut.skillmatch.stress;

import com.dgut.skillmatch.DbFixture;
import com.dgut.skillmatch.config.AppConfig;
import com.dgut.skillmatch.database.ConnectionManager;
import com.dgut.skillmatch.database.TransactionManager;
import com.dgut.skillmatch.exception.BusinessException;
import com.dgut.skillmatch.model.MatchDetail;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.repository.AuditLogDao;
import com.dgut.skillmatch.repository.CareerPreferenceDao;
import com.dgut.skillmatch.repository.CertificateDao;
import com.dgut.skillmatch.repository.ExperienceDao;
import com.dgut.skillmatch.repository.JobCategoryDao;
import com.dgut.skillmatch.repository.JobDao;
import com.dgut.skillmatch.repository.JobMajorDao;
import com.dgut.skillmatch.repository.JobSkillDao;
import com.dgut.skillmatch.repository.LearningPathDao;
import com.dgut.skillmatch.repository.LearningResourceDao;
import com.dgut.skillmatch.repository.MajorDao;
import com.dgut.skillmatch.repository.MatchResultDao;
import com.dgut.skillmatch.repository.ProjectDao;
import com.dgut.skillmatch.repository.RecommendationRunDao;
import com.dgut.skillmatch.repository.SkillDao;
import com.dgut.skillmatch.repository.StudentDao;
import com.dgut.skillmatch.repository.StudentSkillDao;
import com.dgut.skillmatch.repository.UserDao;
import com.dgut.skillmatch.service.AccessService;
import com.dgut.skillmatch.service.LearningPathService;
import com.dgut.skillmatch.service.RecommendationService;
import com.dgut.skillmatch.service.Session;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 压力与边界自动化(规格 ST-01/ST-02/ST-10/ST-12):
 * - ST-01 重复生成:同一学生连续生成 50 次 —— 每次生成都是新运行
 *   (runId 严格递增、互不相同),recommendation_runs 恰留 50 行;
 * - ST-02 并发生成:十个学生十线程经 CyclicBarrier 同时触发 generate,
 *   断言零异常、十个 runId 全为正且互不相同(池大小 10,排队可接受);
 * - ST-10 边界:已发布岗位全部临时归档 → generate 抛 BIZ-006
 *   「暂无可推荐岗位」;try/finally 恰还原所存 id 的行,发布数回到原值
 *   (该用例最后执行,不干扰其余用例;种子岗位状态被完整还原);
 *   伴生边界:无技能但填了偏好的学生在发布岗位存在时 generate 照常成功
 *   (源码实际行为:零技能分候选,无技能校验拒绝;v2.0 完全空画像
 *   保护口径见 RecommendationEmptyProfileTest);
 * - ST-12 冒烟时延(预算宽松,非基准):预热一次 generate 后,
 *   generate < 1000ms、getMatchDetail(详情读) < 200ms、
 *   学生首屏 activePath < 500ms。
 * 夹具用户全部 t- 前缀,@BeforeAll/@AfterAll 均走 DbFixture.wipeTestRows()。
 */
@Tag("stress")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class StressAndBoundaryTest {

    // ------------------------------------------------------------ 口径常量

    /** ST-01 重复生成次数(规格字面量:50)。 */
    private static final int REPEAT_GENERATIONS = 50;
    /** ST-02 并发学生数(= 线程数;池大小 10,恰好放得下)。 */
    private static final int CONCURRENT_STUDENTS = 10;
    /** ST-12 冒烟预算:推荐生成一次低于 1000 毫秒。 */
    private static final long ONE_SECOND_MS = 1000;
    /** ST-12 冒烟预算:getMatchDetail 单查低于 200 毫秒。 */
    private static final long MATCH_DETAIL_BUDGET_MS = 200;
    /** ST-12 冒烟预算:学生首屏 activePath 读低于 500 毫秒。 */
    private static final long FIRST_SCREEN_BUDGET_MS = 500;
    /** ST-02 线程 join 超时(毫秒)。 */
    private static final long JOIN_TIMEOUT_MS = 60_000;
    /** ST-02 栅栏等待超时(秒;防个别线程故障时其余线程永久等待)。 */
    private static final long BARRIER_TIMEOUT_SECONDS = 30;
    /** 夹具学生 Java 技能等级。 */
    private static final int JAVA_SKILL_LEVEL = 4;
    /** 直插学习路径步骤预计工时(与 main 侧 DEFAULT_HOURS 口径一致)。 */
    private static final int PATH_STEP_HOURS = 8;
    /** 直插路径标题(含「能力补齐计划」子串,对齐 generateFromLatest 口径)。 */
    private static final String PATH_TITLE = "测试目标岗位 能力补齐计划";

    // ------------------------------------------------------------ 夹具状态

    /** 全程共享的服务实例(服务仅持 final DAO 字段,无可变状态,线程安全)。 */
    private static RecommendationService recommendationService;
    private static LearningPathService pathService;

    private static long userRepeat;
    private static long studentRepeat;
    private static final long[] concurrentUserIds = new long[CONCURRENT_STUDENTS];
    private static final long[] concurrentStudentIds = new long[CONCURRENT_STUDENTS];
    private static long userBoundary;
    private static long studentBoundary;
    private static long userNoSkill;
    private static long studentNoSkill;
    private static long userTiming;
    private static long studentTiming;

    @BeforeAll
    static void seedFixture() {
        DbFixture.wipeTestRows();
        long javaSkill = DbFixture.queryLong("SELECT id FROM skills WHERE name = 'Java'");
        assertTrue(javaSkill > 0, "种子应含 Java 技能(运行期解析)");
        // ST-01:重复生成学生(带 Java 技能 → 生成必有候选)
        userRepeat = DbFixture.insertTestUser("t-strep", Role.STUDENT, "重复生");
        studentRepeat = DbFixture.insertTestStudent(userRepeat, "20246301", "重复生", true);
        DbFixture.insertTestStudentSkill(studentRepeat, javaSkill, JAVA_SKILL_LEVEL);
        // ST-02:十个并发学生(人手 Java 技能)
        for (int i = 0; i < CONCURRENT_STUDENTS; i++) {
            long userId = DbFixture.insertTestUser(
                    "t-stc" + (i + 1), Role.STUDENT, "并发" + (i + 1));
            long studentId = DbFixture.insertTestStudent(
                    userId, "20246" + String.format("%03d", 401 + i), "并发" + (i + 1), true);
            concurrentUserIds[i] = userId;
            concurrentStudentIds[i] = studentId;
            DbFixture.insertTestStudentSkill(studentId, javaSkill, JAVA_SKILL_LEVEL);
        }
        // ST-10:无发布岗位边界用学生(带 Java 技能,排除无技能干扰)
        userBoundary = DbFixture.insertTestUser("t-stbnd", Role.STUDENT, "边界生");
        studentBoundary = DbFixture.insertTestStudent(userBoundary, "20246501", "边界生", true);
        DbFixture.insertTestStudentSkill(studentBoundary, javaSkill, JAVA_SKILL_LEVEL);
        // 伴生边界:无任何技能的学生(不插 student_skills 行;v2.0 起补一条求职偏好,
        // 只拦「四无」空画像的 BIZ-007 不影响「无技能但填了偏好」的画像生成)
        userNoSkill = DbFixture.insertTestUser("t-stnos", Role.STUDENT, "无技生");
        studentNoSkill = DbFixture.insertTestStudent(userNoSkill, "20246601", "无技生", true);
        insertTestPreference(studentNoSkill);
        // ST-12:计时学生(带 Java 技能 + 一条 ACTIVE 学习路径供首屏 activePath 读)
        userTiming = DbFixture.insertTestUser("t-sttim", Role.STUDENT, "计时生");
        studentTiming = DbFixture.insertTestStudent(userTiming, "20246701", "计时生", true);
        DbFixture.insertTestStudentSkill(studentTiming, javaSkill, JAVA_SKILL_LEVEL);
        insertActivePathForTimingStudent();
        // 服务只装配一次,ST-02 十线程共享同一实例
        recommendationService = buildRecommendationService();
        pathService = buildLearningPathService();
    }

    @AfterAll
    static void cleanUp() {
        DbFixture.wipeTestRows();
    }

    // ------------------------------------------------------------ ST-01 重复生成

    /**
     * ST-01:同一学生连续生成 50 次 —— 每次生成都新建运行
     * (runId 严格递增 ⇒ 单调增长),50 个 runId 互不相同,
     * 运行表对该学生恰留 50 行(每行 = 一次生成)。
     */
    @Test
    @Order(1)
    @DisplayName("ST-01 重复生成 50 次:runId 严格递增互不相同,运行恰 50 行")
    void repeatedGenerationCreatesNewRunEveryTime() {
        List<Long> runIds = new ArrayList<>();
        long previousRunId = 0;
        for (int i = 0; i < REPEAT_GENERATIONS; i++) {
            long runId = recommendationService.generate(sessionRepeat(), studentRepeat).runId();
            assertTrue(runId > previousRunId, "第 " + (i + 1) + " 次生成 runId 应严格递增: "
                    + runId + " > " + previousRunId);
            runIds.add(runId);
            previousRunId = runId;
        }
        assertEquals(REPEAT_GENERATIONS, new HashSet<>(runIds).size(),
                "50 次生成的 runId 应互不相同");
        assertEquals(REPEAT_GENERATIONS, DbFixture.count("recommendation_runs",
                        "WHERE student_id = " + studentRepeat),
                "该学生 recommendation_runs 应恰有 50 行(每次生成一行)");
    }

    // ------------------------------------------------------------ ST-02 并发生成

    /**
     * ST-02:十个学生十线程,CyclicBarrier 同时放行,generate 时间上重叠。
     * 每线程只做 generate(会话为轻量 record,线程内各自构造);
     * 返回值/异常进线程安全集合。断言:零异常、十个 runId 全正且互不相同。
     */
    @Test
    @Order(2)
    @DisplayName("ST-02 十学生十线程并发 generate:零异常,runId 全正且互不相同")
    void concurrentGenerationTenThreadsZeroExceptions() throws InterruptedException {
        CyclicBarrier barrier = new CyclicBarrier(CONCURRENT_STUDENTS);
        ConcurrentLinkedQueue<Long> runIds = new ConcurrentLinkedQueue<>();
        ConcurrentLinkedQueue<Throwable> throwables = new ConcurrentLinkedQueue<>();
        List<Thread> threads = new ArrayList<>();
        for (int i = 0; i < CONCURRENT_STUDENTS; i++) {
            final int index = i;
            Thread thread = new Thread(() -> {
                try {
                    Session ownSession = new Session(concurrentUserIds[index],
                            "t-stc" + (index + 1), Role.STUDENT, "并发" + (index + 1));
                    barrier.await(BARRIER_TIMEOUT_SECONDS, TimeUnit.SECONDS);
                    RecommendationService.GenerationResult result =
                            recommendationService.generate(ownSession,
                                    concurrentStudentIds[index]);
                    runIds.add(result.runId());
                } catch (Throwable t) {
                    throwables.add(t);
                }
            }, "st02-thread-" + (index + 1));
            threads.add(thread);
            thread.start();
        }
        for (Thread thread : threads) {
            thread.join(JOIN_TIMEOUT_MS);
            assertFalse(thread.isAlive(), "线程应在 join 超时内结束: " + thread.getName());
        }
        assertTrue(throwables.isEmpty(), "并发 generate 不应抛任何异常: " + throwables);
        assertEquals(CONCURRENT_STUDENTS, runIds.size(), "每个线程应各产出一个 runId");
        for (long runId : runIds) {
            assertTrue(runId > 0, "runId 应为正数: " + runId);
        }
        assertEquals(CONCURRENT_STUDENTS, new HashSet<>(runIds).size(),
                "十个线程的 runId 应互不相同");
    }

    // ------------------------------------------------------------ 伴生边界:无技能学生

    /**
     * 伴生边界:发布岗位存在时,无任何技能的学生 generate ——
     * 源码实际行为:loadProfile 放行空技能画像,publishedJobs 非空即继续,
     * MatchEngine 对未掌握技能计 0 分 → 生成成功(零技能分候选),
     * 不存在「无技能则拒绝」的校验分支。断言该实际行为。
     * (v2.0:该学生带一条求职偏好,不触发 BIZ-007 完全空画像保护;
     * 「四无」画像被拦的口径由 RecommendationEmptyProfileTest 覆盖。)
     */
    @Test
    @Order(3)
    @DisplayName("无技能学生(已填偏好)generate 实际行为:零技能分候选,生成成功不抛异常")
    void noSkillStudentGenerateSucceedsWithZeroSkillCandidates() {
        assertEquals(0, DbFixture.count("student_skills",
                        "WHERE student_id = " + studentNoSkill),
                "边界前提:该学生确无 student_skills 行");
        List<Long> publishedIds = publishedJobIds();
        assertFalse(publishedIds.isEmpty(), "种子应存在已发布岗位(前置)");
        RecommendationService.GenerationResult result =
                recommendationService.generate(sessionNoSkill(), studentNoSkill);
        assertTrue(result.runId() > 0, "无技能学生 generate 应成功(源码无技能校验)");
        assertEquals(publishedIds.size(), result.candidateCount(),
                "候选数应为全部已发布岗位数(技能不影响候选范围)");
        int expectedTopN = Math.min(AppConfig.load().topN(), result.candidateCount());
        assertEquals(expectedTopN, result.topN(), "topN = min(配置上限, 候选数)");
        assertEquals(expectedTopN, result.results().size(), "返回条数应等于 topN");
        Set<Long> publishedSet = new HashSet<>(publishedIds);
        for (MatchDetail detail : result.results()) {
            assertTrue(publishedSet.contains(detail.jobId()),
                    "结果岗位应来自已发布岗位: " + detail.jobId());
        }
    }

    // ------------------------------------------------------------ ST-12 冒烟时延

    /**
     * ST-12:先做一次不计时预热(池初始化 + 预编译语句缓存,标注为预热),
     * 再计时三个热路径 —— generate < 1000ms、getMatchDetail(详情读,
     * 选定该读法) < 200ms、学生首屏 activePath < 500ms。
     * 冒烟预算,宽松非基准。
     */
    @Test
    @Order(4)
    @DisplayName("ST-12 冒烟时延:generate<1000ms,getMatchDetail<200ms,首屏activePath<500ms")
    void timingBudgetsForHotOperations() {
        // 预热(不计时):首次 generate 触发池初始化与语句缓存
        RecommendationService.GenerationResult warmUp =
                recommendationService.generate(sessionTiming(), studentTiming);
        assertTrue(warmUp.runId() > 0, "预热生成应成功");
        assertFalse(warmUp.results().isEmpty(), "预热生成应返回结果");
        long topJobId = warmUp.results().get(0).jobId();

        long generateMs = TimingKit.timedMillis(
                () -> recommendationService.generate(sessionTiming(), studentTiming));
        assertTrue(generateMs < ONE_SECOND_MS,
                "推荐生成应低于 1000 毫秒,实际 " + generateMs + " 毫秒");

        MatchDetail[] detailHolder = new MatchDetail[1];
        long detailMs = TimingKit.timedMillis(() ->
                detailHolder[0] = recommendationService.getMatchDetail(
                        sessionTiming(), warmUp.runId(), topJobId));
        assertNotNull(detailHolder[0], "getMatchDetail(计时选定的详情读)应查到该岗位");
        assertTrue(detailMs < MATCH_DETAIL_BUDGET_MS,
                "getMatchDetail 应低于 200 毫秒,实际 " + detailMs + " 毫秒");

        LearningPathService.PathView[] viewHolder = new LearningPathService.PathView[1];
        long activePathMs = TimingKit.timedMillis(() ->
                viewHolder[0] = pathService.activePath(sessionTiming(), studentTiming));
        LearningPathService.PathView firstScreen = viewHolder[0];
        assertNotNull(firstScreen, "首屏 activePath 应有进行中路径");
        assertEquals(4, firstScreen.items().size(), "首屏路径应带 4 个条目");
        assertTrue(activePathMs < FIRST_SCREEN_BUDGET_MS,
                "首屏 activePath 应低于 500 毫秒,实际 " + activePathMs + " 毫秒");
    }

    // ------------------------------------------------------------ ST-10 无发布岗位边界(最后执行)

    /**
     * ST-10(最后执行,不干扰其余用例):先把存下的已发布岗位行
     * (且仅这些行)临时置 ARCHIVED → generate 应抛 BIZ-006
     * 「暂无可推荐岗位」;finally 恰把这些行还原 PUBLISHED,
     * 发布数回到原值 —— 后续整套装跑依赖的种子岗位状态不被破坏。
     */
    @Test
    @Order(5)
    @DisplayName("ST-10 无已发布岗位:generate 抛 BIZ-006,finally 恰还原所存行")
    void noPublishedJobsBoundaryThrowsBizZeroZeroSixAndRestores() {
        List<Long> publishedIds = publishedJobIds();
        assertFalse(publishedIds.isEmpty(), "种子应存在已发布岗位(前置)");
        long publishedBefore = DbFixture.queryLong(
                "SELECT COUNT(*) FROM jobs WHERE status = 'PUBLISHED'");
        try {
            updateJobStatusForIds(publishedIds, "ARCHIVED");
            assertEquals(0, DbFixture.queryLong(
                            "SELECT COUNT(*) FROM jobs WHERE status = 'PUBLISHED'"),
                    "边界期间已发布岗位应清零");
            BusinessException ex = assertThrows(BusinessException.class,
                    () -> recommendationService.generate(sessionBoundary(), studentBoundary),
                    "无已发布岗位时 generate 应抛 BIZ-006");
            assertEquals("BIZ-006", ex.getErrorCode(), "边界错误码应为 BIZ-006");
            assertTrue(ex.getMessage().contains("暂无可推荐岗位"),
                    "BIZ-006 文案应含「暂无可推荐岗位」: " + ex.getMessage());
        } finally {
            updateJobStatusForIds(publishedIds, "PUBLISHED");
        }
        assertEquals(publishedBefore, DbFixture.queryLong(
                        "SELECT COUNT(*) FROM jobs WHERE status = 'PUBLISHED'"),
                "还原后发布岗位数应回到原值 " + publishedBefore);
    }

    // ------------------------------------------------------------ 会话工厂

    private static Session sessionRepeat() {
        return new Session(userRepeat, "t-strep", Role.STUDENT, "重复生");
    }

    private static Session sessionNoSkill() {
        return new Session(userNoSkill, "t-stnos", Role.STUDENT, "无技生");
    }

    private static Session sessionBoundary() {
        return new Session(userBoundary, "t-stbnd", Role.STUDENT, "边界生");
    }

    private static Session sessionTiming() {
        return new Session(userTiming, "t-sttim", Role.STUDENT, "计时生");
    }

    // ------------------------------------------------------------ SQL 助手(守门)

    /** 当前已发布岗位 id 列表(守门后查询,只读)。 */
    private static List<Long> publishedJobIds() {
        return DbFixture.manager().withConn(conn -> {
            DbFixture.guard(conn);
            List<Long> ids = new ArrayList<>();
            try (Statement st = conn.createStatement();
                 ResultSet rs = st.executeQuery(
                         "SELECT id FROM jobs WHERE status = 'PUBLISHED' ORDER BY id")) {
                while (rs.next()) {
                    ids.add(rs.getLong(1));
                }
            }
            return ids;
        });
    }

    /** 恰对给定 id 的岗位行改状态(不触碰任何未存下的行;守门后执行)。 */
    private static void updateJobStatusForIds(List<Long> jobIds, String status) {
        DbFixture.manager().withConn(conn -> {
            DbFixture.guard(conn);
            for (Long id : jobIds) {
                try (PreparedStatement ps = conn.prepareStatement(
                        "UPDATE jobs SET status = ? WHERE id = ?")) {
                    ps.setString(1, status);
                    ps.setLong(2, id);
                    ps.executeUpdate();
                }
            }
        });
    }

    /** 给计时学生直插一条 4 步 ACTIVE 路径(首屏 activePath 读到真实条目)。 */
    /**
     * 无技能学生补一条求职偏好(v2.0 BIZ-007 只拦「无技能+无项目+无实习+无偏好」
     * 的完全空画像;无技能但填了偏好的画像照常生成,本测试断言的正是后者)。
     */
    private static void insertTestPreference(long studentId) {
        DbFixture.manager().withConn(conn -> {
            DbFixture.guard(conn);
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO career_preferences (student_id, preferred_category_id,"
                            + " preferred_city, salary_min, salary_max)"
                            + " VALUES (?, 1, '东莞', 4000, 6000)")) {
                ps.setLong(1, studentId);
                ps.executeUpdate();
            }
            return null;
        });
    }

    private static void insertActivePathForTimingStudent() {
        long[] skillIds = {
                DbFixture.queryLong("SELECT id FROM skills WHERE name = 'Java'"),
                DbFixture.queryLong("SELECT id FROM skills WHERE name = 'SQL'"),
                DbFixture.queryLong("SELECT id FROM skills WHERE name = 'Go'"),
                DbFixture.queryLong(
                        "SELECT id FROM skills WHERE name = 'Spring Boot'")};
        for (long skillId : skillIds) {
            assertTrue(skillId > 0, "种子应含四项技能(Java/SQL/Go/Spring Boot)");
        }
        long targetJobId = DbFixture.queryLong(
                "SELECT MIN(id) FROM jobs WHERE status = 'PUBLISHED'");
        assertTrue(targetJobId > 0, "种子应存在已发布岗位");
        LearningPathDao pathDao = new LearningPathDao(DbFixture.manager());
        DbFixture.manager().withConn(conn -> {
            DbFixture.guard(conn);
            long pathId = pathDao.insert(conn, studentTiming, targetJobId, PATH_TITLE);
            for (int i = 0; i < skillIds.length; i++) {
                pathDao.insertItem(conn, pathId, skillIds[i], null, i + 1, PATH_STEP_HOURS);
            }
            return null;
        });
    }

    // ------------------------------------------------------------ 装配(模板同款)

    private static RecommendationService buildRecommendationService() {
        ConnectionManager m = DbFixture.manager();
        return new RecommendationService(accessService(), new TransactionManager(m),
                AppConfig.load(), new StudentDao(m), new MajorDao(m),
                new StudentSkillDao(m), new ProjectDao(m), new ExperienceDao(m),
                new CertificateDao(m), new CareerPreferenceDao(m), new JobDao(m),
                new JobSkillDao(m), new JobMajorDao(m), new JobCategoryDao(m),
                new RecommendationRunDao(m), new MatchResultDao(m), new AuditLogDao(m));
    }

    private static LearningPathService buildLearningPathService() {
        ConnectionManager m = DbFixture.manager();
        return new LearningPathService(accessService(), new TransactionManager(m),
                new LearningPathDao(m), new LearningResourceDao(m), new SkillDao(m),
                new StudentSkillDao(m), new RecommendationRunDao(m), new MatchResultDao(m));
    }

    private static AccessService accessService() {
        ConnectionManager m = DbFixture.manager();
        return new AccessService(new UserDao(m), new StudentDao(m));
    }

    // ------------------------------------------------------------ 计时工具

    /** ST-12 计时工具:nanoTime 差值取毫秒(long)。 */
    private static final class TimingKit {
        static long timedMillis(Runnable operation) {
            long start = System.nanoTime();
            operation.run();
            return (System.nanoTime() - start) / 1_000_000;
        }
    }
}