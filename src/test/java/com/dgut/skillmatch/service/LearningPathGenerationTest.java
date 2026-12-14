package com.dgut.skillmatch.service;

import com.dgut.skillmatch.DbFixture;
import com.dgut.skillmatch.config.AppConfig;
import com.dgut.skillmatch.database.ConnectionManager;
import com.dgut.skillmatch.database.TransactionManager;
import com.dgut.skillmatch.exception.BusinessException;
import com.dgut.skillmatch.exception.ValidationException;
import com.dgut.skillmatch.model.PathStatus;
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
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * generateFromLatest 全链路集成用例(BUG-002 回归 + GAP-14 补测 LearningPathService 生成路径):
 * - BUG-002(fbd54f9 修复):generateFromLatest 在事务内经 findById(conn, id)
 *   同连接回读——修复前经连接池新连接回读不到未提交行,首次生成必抛
 *   「学习路径生成失败」;回归口径 = 学生本人首次生成成功(事务内回读命中),
 *   路径 + 条目落库且状态 ACTIVE、标题「XX 能力补齐计划」、4-6 步、序号连续;
 * - 生命周期:ACTIVE 存在时再生成 BIZ-005;COMPLETED 后重复完结 BIZ-003;
 *   归档后可再次生成(新推荐运行 + 第二条 ACTIVE 路径);
 * - 前置数据:无推荐运行 → VAL;岗位不在最近一次运行 → VAL(含不存在的 jobId)。
 *
 * <p>夹具全部 t- 前缀;技能为 Java(3)/SQL(2)(差距与优势都有保证的画像)。
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class LearningPathGenerationTest {

    private static long userA;
    private static long studentA;
    private static long userB;
    private static long studentB;
    private static long firstPathId;

    @BeforeAll
    static void seedFixture() {
        DbFixture.wipeTestRows();
        userA = DbFixture.insertTestUser("t-lpgstu", Role.STUDENT, "生成甲");
        studentA = DbFixture.insertTestStudent(userA, "20247501", "生成甲", true);
        userB = DbFixture.insertTestUser("t-lpgno", Role.STUDENT, "无跑乙");
        studentB = DbFixture.insertTestStudent(userB, "20247502", "无跑乙", true);
        long javaSkill = DbFixture.queryLong("SELECT id FROM skills WHERE name = 'Java'");
        long sqlSkill = DbFixture.queryLong("SELECT id FROM skills WHERE name = 'SQL'");
        assertTrue(javaSkill > 0 && sqlSkill > 0, "种子应含 Java 与 SQL 技能(前置)");
        DbFixture.insertTestStudentSkill(studentA, javaSkill, 3);
        DbFixture.insertTestStudentSkill(studentA, sqlSkill, 2);
    }

    @AfterAll
    static void cleanUp() {
        DbFixture.wipeTestRows();
    }

    // ------------------------------------------------------------ BUG-002 回归:首次生成

    @Test
    @Order(1)
    @DisplayName("BUG-002 回归:推荐运行 → 差距 → 事务内回读命中 → 首次生成成功(4-6 步)")
    void generateFromLatestFirstTimeSucceeds() {
        RecommendationService.GenerationResult run =
                recommendationService().generate(sessionA(), studentA);
        assertTrue(run.runId() > 0, "甲应先有一次真实推荐运行");
        assertTrue(run.results().size() >= 1, "运行结果非空(前置)");
        long topJobId = run.results().get(0).jobId();

        var stale = assertThrows(ValidationException.class,
                () -> pathService().generateFromLatest(sessionA(), studentA, topJobId, run.runId() + 1));
        assertTrue(stale.getMessage().contains("不是最新推荐"));
        // BUG-002 修复前:此处必抛 ValidationException(学习路径生成失败)
        //——事务内经池新连接回读不到未提交的 learning_paths 行。
        LearningPathService.PathView view =
                pathService().generateFromLatest(sessionA(), studentA, topJobId);

        assertNotNull(view.path(), "应返回路径实体(BUG-002 回归:事务内回读命中)");
        firstPathId = view.path().id();
        assertTrue(firstPathId > 0, "路径 id 应为正");
        assertEquals(PathStatus.ACTIVE, view.path().status(), "生成后路径 ACTIVE");
        assertEquals(studentA, view.path().studentId(), "路径属于本人");
        assertEquals(topJobId, view.path().targetJobId(), "目标岗位为所选推荐岗位");
        assertTrue(view.path().title().contains("能力补齐计划"),
                "标题口径「岗位名 + 能力补齐计划」: " + view.path().title());

        assertTrue(view.items().size() >= 4 && view.items().size() <= 6,
                "4-6 步口径(附录问题 #4):实际 " + view.items().size() + " 步");
        for (int i = 0; i < view.items().size(); i++) {
            assertEquals(i + 1, view.items().get(i).priority(),
                    "步骤序号从 1 连续编号: 第 " + (i + 1) + " 步");
            assertFalse(view.items().get(i).done(), "初始全部未完成");
            assertTrue(!view.items().get(i).skillName().isBlank(), "步骤技能名非空");
            assertNotNull(view.items().get(i).estimatedHours(), "预计工时应写入");
            assertTrue(view.items().get(i).estimatedHours() > 0, "预计工时为正");
        }

        assertEquals(firstPathId, DbFixture.queryLong(
                "SELECT id FROM learning_paths WHERE student_id = " + studentA
                        + " AND status = 'ACTIVE'"), "ACTIVE 路径行应落库");
        assertEquals(view.items().size(), DbFixture.count("learning_path_items",
                "WHERE path_id = " + firstPathId), "条目行数与视图一致(全量落库)");
        LearningPathService.PathView active = pathService().activePath(sessionA(), studentA);
        assertNotNull(active, "activePath 应读到本人进行中路径");
        assertEquals(firstPathId, active.path().id(), "activePath 指向首次生成的路径");
    }

    @Test
    @Order(2)
    @DisplayName("BIZ-005:已有 ACTIVE 路径时再次生成被拒(4-6 步口径的唯一进行中约束)")
    void regenerateWhileActiveRejected() {
        BusinessException duplicate = assertThrows(BusinessException.class,
                () -> pathService().generateFromLatest(sessionA(), studentA,
                        latestRunTopJobId()),
                "已有进行中路径时再生成");
        assertEquals("BIZ-005", duplicate.getErrorCode(), "重复 ACTIVE 学习路径 BIZ-005");
        assertTrue(duplicate.getMessage().contains("已有进行中"),
                "BIZ-005 文案: " + duplicate.getMessage());
        assertEquals(1, DbFixture.count("learning_paths",
                "WHERE student_id = " + studentA), "被拒后不新增路径行");
    }

    @Test
    @Order(3)
    @DisplayName("生命周期:完结 COMPLETED→重复完结 BIZ-003→归档 ARCHIVED→activePath 空")
    void completeThenArchiveLifecycle() {
        LearningPathService paths = pathService();
        paths.completePath(sessionA(), firstPathId);
        assertEquals("COMPLETED", DbFixture.queryString(
                "SELECT status FROM learning_paths WHERE id = " + firstPathId),
                "完结后 COMPLETED");
        BusinessException again = assertThrows(BusinessException.class,
                () -> paths.completePath(sessionA(), firstPathId), "重复完结");
        assertEquals("BIZ-003", again.getErrorCode(), "非 ACTIVE 不可再完结");
        paths.archivePath(sessionA(), firstPathId);
        assertEquals("ARCHIVED", DbFixture.queryString(
                "SELECT status FROM learning_paths WHERE id = " + firstPathId),
                "归档后 ARCHIVED");
        assertNull(paths.activePath(sessionA(), studentA), "归档后无进行中路径");
    }

    @Test
    @Order(4)
    @DisplayName("归档后再次生成:新推荐运行 → 第二条 ACTIVE 路径(重复生成全链路)")
    void regenerateAfterArchiveSucceeds() {
        RecommendationService.GenerationResult run =
                recommendationService().generate(sessionA(), studentA);
        assertTrue(run.runId() > 0, "第二次推荐运行应成功");
        LearningPathService.PathView second =
                pathService().generateFromLatest(sessionA(), studentA,
                        run.results().get(0).jobId());
        assertTrue(second.path().id() > firstPathId, "第二条路径为新行(id 递增)");
        assertEquals(PathStatus.ACTIVE, second.path().status(), "第二条路径 ACTIVE");
        assertEquals(2, DbFixture.count("learning_paths",
                "WHERE student_id = " + studentA), "历史路径恰两条(1 ARCHIVED + 1 ACTIVE)");
        assertTrue(second.items().size() >= 4 && second.items().size() <= 6,
                "4-6 步口径:实际 " + second.items().size() + " 步");
    }

    // ------------------------------------------------------------ 前置数据与岗位越界

    @Test
    @Order(5)
    @DisplayName("无推荐运行 → VAL 请先生成;岗位不在最近运行(含不存在 jobId)→ VAL")
    void preconditionsAndJobNotInRun() {
        LearningPathService paths = pathService();
        ValidationException noRun = assertThrows(ValidationException.class,
                () -> paths.generateFromLatest(sessionB(), studentB,
                        DbFixture.queryLong("SELECT MIN(id) FROM jobs WHERE status = 'PUBLISHED'")),
                "乙无推荐运行");
        assertTrue(noRun.getMessage().contains("请先生成推荐结果"),
                "无运行文案: " + noRun.getMessage());

        // 测试 4 已给 studentA 留下 ACTIVE 路径;先归档清场,才能命中「岗位不在最近运行」VAL 分支。
        long activePathId = DbFixture.queryLong(
                "SELECT id FROM learning_paths WHERE student_id = " + studentA
                        + " AND status = 'ACTIVE'");
        assertTrue(activePathId > 0, "前置:测试 4 应留下一条 ACTIVE 路径");
        paths.archivePath(sessionA(), activePathId);

        long archivedJobId = DbFixture.queryLong(
                "SELECT MIN(id) FROM jobs WHERE status = 'ARCHIVED'");
        assertTrue(archivedJobId > 0, "种子应有已归档岗位(前置)");
        ValidationException notInRun = assertThrows(ValidationException.class,
                () -> paths.generateFromLatest(sessionA(), studentA, archivedJobId),
                "已归档岗位不在最近一次推荐结果内");
        assertTrue(notInRun.getMessage().contains("不在最近一次推荐结果"),
                "岗位不在结果文案: " + notInRun.getMessage());
        ValidationException missing = assertThrows(ValidationException.class,
                () -> paths.generateFromLatest(sessionA(), studentA, 999_999L),
                "不存在的岗位同样不在结果内");
        assertTrue(missing.getMessage().contains("不在最近一次推荐结果"),
                "不存在岗位文案: " + missing.getMessage());
    }

    // ------------------------------------------------------------ 装配与会话

    private static LearningPathService pathService() {
        ConnectionManager m = DbFixture.manager();
        return new LearningPathService(accessService(), new TransactionManager(m),
                new LearningPathDao(m), new LearningResourceDao(m), new SkillDao(m),
                new StudentSkillDao(m), new RecommendationRunDao(m), new MatchResultDao(m));
    }

    private static RecommendationService recommendationService() {
        ConnectionManager m = DbFixture.manager();
        return new RecommendationService(accessService(), new TransactionManager(m),
                AppConfig.load(), new StudentDao(m), new MajorDao(m),
                new StudentSkillDao(m), new ProjectDao(m), new ExperienceDao(m),
                new CertificateDao(m), new CareerPreferenceDao(m), new JobDao(m),
                new JobSkillDao(m), new JobMajorDao(m), new JobCategoryDao(m),
                new RecommendationRunDao(m), new MatchResultDao(m), new AuditLogDao(m));
    }

    private static AccessService accessService() {
        ConnectionManager m = DbFixture.manager();
        return new AccessService(new UserDao(m), new StudentDao(m));
    }

    private static Session sessionA() {
        return new Session(userA, "t-lpgstu", Role.STUDENT, "生成甲");
    }

    private static Session sessionB() {
        return new Session(userB, "t-lpgno", Role.STUDENT, "无跑乙");
    }

    /** 甲最近一次推荐运行里总分最高的岗位 id(listByStudent 取最新一行)。 */
    private static long latestRunTopJobId() {
        List<com.dgut.skillmatch.model.RecommendationRun> runs =
                new RecommendationRunDao(DbFixture.manager()).listByStudent(studentA, 1);
        assertTrue(!runs.isEmpty(), "甲应有推荐运行(前置)");
        long runId = runs.get(0).id();
        return findTopJobOfRun(runId);
    }

    private static long findTopJobOfRun(long runId) {
        return DbFixture.queryLong(
                "SELECT job_id FROM match_results WHERE run_id = " + runId
                        + " ORDER BY total_score DESC, confidence DESC, job_id ASC LIMIT 1");
    }
}