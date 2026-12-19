package com.dgut.skillmatch.service;

import com.dgut.skillmatch.DbFixture;
import com.dgut.skillmatch.config.AppConfig;
import com.dgut.skillmatch.database.ConnectionManager;
import com.dgut.skillmatch.database.TransactionManager;
import com.dgut.skillmatch.exception.AuthorizationException;
import com.dgut.skillmatch.exception.BusinessException;
import com.dgut.skillmatch.exception.SkillMatchException;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 11.2 学习路径权限用例(E.14):
 * - 生成仅学生本人:老师/管理员 AUTH-004,其他学生跨人 AUTH-005,
 *   岗位不在最近一次推荐结果 → VAL;
 * - 查看按 READ 权限:本人/已授权老师(share=1)/管理员放行,
 *   其他学生 AUTH-005,未登录 AUTH-003,pathId 不存在 → VAL;
 * - 进度勾选/完结/归档仅学生本人:老师/管理员 AUTH-004,
 *   间接 pathId/itemId 越权 AUTH-005,条目不存在 → VAL;
 * - 生命周期:已有进行中路径再生成 → BIZ-005;ACTIVE→COMPLETED 后
 *   重复完结 → BIZ-003;归档后无进行中路径。
 *
 * <p>BUG-002(已知,main 侧待修):generateFromLatest 在事务内用不带 conn 的
 * findById 经池新连接回读,读不到未提交行 → 学生首次成功生成必抛
 * 「学习路径生成失败」。因此甲的路径数据由 LearningPathDao 直插
 * (Connection 版 insert/insertItem,与 main 同款事务内调用方式),
 * generateFromLatest 的 4-6 步生成逻辑不覆盖;
 * 权限拒绝断言都先于坏分支抛出,不受影响。
 * 用 @Order 固定生命周期用例在最后(fixture 先备好 ACTIVE 路径)。
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class LearningPathSelfOnlyTest {

    /** 直插标题:须含「能力补齐计划」子串(对齐 generateFromLatest 的标题口径)。 */
    private static final String PATH_TITLE = "测试目标岗位 能力补齐计划";
    /** 直插步骤预计工时(对齐 main 侧 DEFAULT_HOURS 口径)。 */
    private static final int STEP_HOURS = 8;

    private static long userA;
    private static long studentA;
    private static long userB;
    private static long studentB;
    private static long teacherUser;
    private static long adminUser;
    private static long pathId;
    private static long itemId;
    /** 四个技能 id 运行期解析,不硬编码种子 id。 */
    private static long javaSkill;
    private static long sqlSkill;
    private static long goSkill;
    private static long bootSkill;
    /** 最小岗位 id(已发布)/ 最小已归档岗位 id。 */
    private static long minJobId;
    private static long archivedJobId;

    @BeforeAll
    static void seedFixture() {
        DbFixture.wipeTestRows();
        // 甲:被查看/被越权的目标学生(share=1 → 已授权老师可读);
        // 乙:操作者学生(先有真实推荐运行,再做「岗位不在结果」断言)。
        userA = DbFixture.insertTestUser("t-lpstu", Role.STUDENT, "路径甲");
        studentA = DbFixture.insertTestStudent(userA, "314159401", "路径甲", true);
        userB = DbFixture.insertTestUser("t-lpoth", Role.STUDENT, "路径乙");
        studentB = DbFixture.insertTestStudent(userB, "314159403", "路径乙", true);
        teacherUser = DbFixture.insertTestUser("t-lptea", Role.ADVISOR, "路径师");
        adminUser = DbFixture.insertTestUser("t-lpadmin", Role.ADMIN, "路径管");
        javaSkill = DbFixture.queryLong("SELECT id FROM skills WHERE name = 'Java'");
        sqlSkill = DbFixture.queryLong("SELECT id FROM skills WHERE name = 'SQL'");
        goSkill = DbFixture.queryLong("SELECT id FROM skills WHERE name = 'Go'");
        bootSkill = DbFixture.queryLong("SELECT id FROM skills WHERE name = 'Spring Boot'");
        minJobId = DbFixture.queryLong("SELECT MIN(id) FROM jobs");
        archivedJobId = DbFixture.queryLong(
                "SELECT MIN(id) FROM jobs WHERE status = 'ARCHIVED'");
        assertTrue(javaSkill > 0 && sqlSkill > 0 && goSkill > 0 && bootSkill > 0,
                "种子技能应齐全(Java/SQL/Go/Spring Boot)");
        assertTrue(minJobId > 0, "种子数据应保证存在已发布岗位");
        assertTrue(archivedJobId > 0, "种子数据应保证至少一个已归档岗位");
        DbFixture.insertTestStudentSkill(studentA, javaSkill, 4);
        DbFixture.insertTestStudentSkill(studentB, javaSkill, 4);
        // 乙先有一次真实推荐运行(本人身份,含 Java 技能 → 生成成功)。
        RecommendationService.GenerationResult run =
                recommendationService().generate(sessionB(), studentB);
        assertTrue(run.runId() > 0, "乙的推荐运行应生成成功");
        // 已知事务内回读缺陷(见类注释):generateFromLatest 首次成功生成必抛
        // 「学习路径生成失败」,甲的路径改由 DAO 直插(Connection 版事务签名)。
        LearningPathDao pathDao = new LearningPathDao(DbFixture.manager());
        DbFixture.manager().withConn(conn -> {
            long pid = pathDao.insert(conn, studentA, minJobId, PATH_TITLE);
            long[] skillIds = {javaSkill, sqlSkill, goSkill, bootSkill};
            for (int i = 0; i < skillIds.length; i++) {
                pathDao.insertItem(conn, pid, skillIds[i], null, i + 1, STEP_HOURS);
            }
            pathId = pid;
            itemId = pathDao.listItems(pid).get(0).id();
            return null;
        });
        assertTrue(pathId > 0, "fixture 应直插学习路径");
        assertTrue(itemId > 0, "fixture 应取到优先级 1 的条目");
    }

    @AfterAll
    static void cleanUp() {
        DbFixture.wipeTestRows();
    }

    // ------------------------------------------------------------ 生成权限

    @Test
    @Order(1)
    @DisplayName("生成仅本人:老师/管理员 AUTH-004;其他学生跨人 AUTH-005;岗位越界 VAL")
    void generateOnlyForSelf() {
        LearningPathService paths = pathService();
        assertAuth004(() -> paths.generateFromLatest(teacherSession(), studentA, minJobId),
                "老师代生成学习路径");
        assertAuth004(() -> paths.generateFromLatest(adminSession(), studentA, minJobId),
                "管理员代生成学习路径");
        assertAuth005(() -> paths.generateFromLatest(sessionB(), studentA, minJobId),
                "其他学生对甲生成路径");
        ValidationException archived = assertThrows(ValidationException.class,
                () -> paths.generateFromLatest(sessionB(), studentB, archivedJobId),
                "已归档岗位不在乙的最近一次推荐结果内");
        assertTrue(archived.getMessage().contains("不在最近一次推荐结果"),
                "岗位不在结果内文案: " + archived.getMessage());
        ValidationException missing = assertThrows(ValidationException.class,
                () -> paths.generateFromLatest(sessionB(), studentB, 999_999L),
                "不存在的岗位同样不在结果内");
        assertTrue(missing.getMessage().contains("不在最近一次推荐结果"),
                "不存在岗位同走该文案: " + missing.getMessage());
    }

    // ------------------------------------------------------------ 路径结构(直插断言)

    @Test
    @Order(2)
    @DisplayName("路径结构:直插路径 ACTIVE + 4 步 + 序号从 1 连续 + 全部未完成")
    void pathStructure() {
        LearningPathService.PathView view = pathService().viewPath(sessionA(), pathId);
        assertEquals(PathStatus.ACTIVE, view.path().status(), "直插路径为进行中");
        assertEquals(studentA, view.path().studentId(), "路径属于本人");
        assertEquals(minJobId, view.path().targetJobId(), "目标岗位为种子最小 id 的岗位");
        assertTrue(view.path().title().contains("能力补齐计划"),
                "标题口径: " + view.path().title());
        assertEquals(4, view.items().size(), "fixture 直插 4 步(结构断言,不覆盖 4-6 步生成逻辑)");
        for (int i = 0; i < view.items().size(); i++) {
            assertEquals(i + 1, view.items().get(i).priority(), "步骤序号从 1 连续编号");
            assertFalse(view.items().get(i).done(), "初始全部未完成");
            assertFalse(view.items().get(i).skillName().isBlank(), "步骤技能名非空");
        }
    }

    // ------------------------------------------------------------ 查看矩阵与越权

    @Test
    @Order(3)
    @DisplayName("查看矩阵:本人/已授权老师/管理员放行;其他学生 AUTH-005;未登录 AUTH-003")
    void viewPermissionMatrix() {
        LearningPathService paths = pathService();
        assertEquals(1, paths.listPaths(sessionA(), studentA).size(), "本人看自己的列表");
        assertEquals(1, paths.listPaths(teacherSession(), studentA).size(),
                "已授权(share=1)老师可读列表");
        assertEquals(1, paths.listPaths(adminSession(), studentA).size(), "管理员可读列表");
        assertAuth005(() -> paths.listPaths(sessionB(), studentA), "其他学生列表越权");
        assertAuth003(() -> paths.listPaths(null, studentA), "未登录看列表");
        LearningPathService.PathView active = paths.activePath(sessionA(), studentA);
        assertNotNull(active, "本人进行中路径非空");
        assertEquals(pathId, active.path().id(), "activePath 指向该 ACTIVE 路径");
        assertAuth005(() -> paths.activePath(sessionB(), studentA), "其他学生借 activePath 越权");
        assertEquals(4, paths.activePath(teacherSession(), studentA).items().size(),
                "已授权老师可读进行中路径条目");
        assertAuth005(() -> paths.viewPath(sessionB(), pathId), "其他学生借 pathId 越权");
        assertAuth003(() -> paths.viewPath(null, pathId), "未登录借 pathId 查看");
        ValidationException missingPath = assertThrows(ValidationException.class,
                () -> paths.viewPath(sessionA(), 999_999L), "pathId 不存在");
        assertTrue(missingPath.getMessage().contains("学习路径不存在"),
                "pathId 不存在文案: " + missingPath.getMessage());
    }

    // ------------------------------------------------------------ 进度勾选仅本人

    @Test
    @Order(4)
    @DisplayName("进度勾选仅本人:老师/管理员 AUTH-004;其他学生借 itemId AUTH-005;本人正反勾选")
    void progressOnlyOwnStudent() {
        LearningPathService paths = pathService();
        assertAuth004(() -> paths.markItemDone(teacherSession(), itemId, true), "老师勾进度");
        assertAuth004(() -> paths.markItemDone(adminSession(), itemId, true), "管理员勾进度");
        assertAuth005(() -> paths.markItemDone(sessionB(), itemId, true),
                "其他学生借 itemId 越权");
        ValidationException missing = assertThrows(ValidationException.class,
                () -> paths.markItemDone(sessionA(), 999_999L, true), "条目不存在");
        assertTrue(missing.getMessage().contains("学习路径条目不存在"),
                "条目不存在文案: " + missing.getMessage());
        paths.markItemDone(sessionA(), itemId, true);
        assertEquals(1, DbFixture.queryLong(
                "SELECT done FROM learning_path_items WHERE id = " + itemId), "勾选后 done=1");
        paths.markItemDone(sessionA(), itemId, false);
        assertEquals(0, DbFixture.queryLong(
                "SELECT done FROM learning_path_items WHERE id = " + itemId), "取消后 done=0");
    }

    // ------------------------------------------------------------ 生命周期

    @Test
    @Order(5)
    @DisplayName("唯一 ACTIVE:有进行中路径时再生成 BIZ-005")
    void duplicateActivePathRejected() {
        LearningPathService paths = pathService();
        BusinessException duplicate = assertThrows(BusinessException.class,
                () -> paths.generateFromLatest(sessionA(), studentA, minJobId),
                "已有 ACTIVE 路径时再生成");
        assertEquals("BIZ-005", duplicate.getErrorCode(), "重复 ACTIVE 学习路径 BIZ-005");
        assertTrue(duplicate.getMessage().contains("已有进行中"),
                "BIZ-005 文案: " + duplicate.getMessage());
    }

    @Test
    @Order(6)
    @DisplayName("完结与归档仅本人:老师 AUTH-004;乙越权 AUTH-005;COMPLETED 后重复完结 BIZ-003")
    void completeAndArchiveLifecycle() {
        LearningPathService paths = pathService();
        assertAuth004(() -> paths.completePath(teacherSession(), pathId), "老师完结");
        assertAuth004(() -> paths.archivePath(teacherSession(), pathId), "老师归档");
        assertAuth005(() -> paths.completePath(sessionB(), pathId), "乙借 pathId 完结");
        ValidationException missing = assertThrows(ValidationException.class,
                () -> paths.completePath(sessionA(), 999_999L), "pathId 不存在完结");
        assertTrue(missing.getMessage().contains("学习路径不存在"),
                "pathId 不存在文案: " + missing.getMessage());
        paths.completePath(sessionA(), pathId);
        assertEquals("COMPLETED", DbFixture.queryString(
                "SELECT status FROM learning_paths WHERE id = " + pathId), "完结后 COMPLETED");
        assertTerminalStepUnchanged(paths);
        BusinessException again = assertThrows(BusinessException.class,
                () -> paths.completePath(sessionA(), pathId), "重复完结");
        assertEquals("BIZ-003", again.getErrorCode(), "非 ACTIVE 不可再完结");
        assertTrue(again.getMessage().contains("状态不允许"),
                "BIZ-003 文案: " + again.getMessage());
        paths.archivePath(sessionA(), pathId);
        assertEquals("ARCHIVED", DbFixture.queryString(
                "SELECT status FROM learning_paths WHERE id = " + pathId), "归档后 ARCHIVED");
        assertTerminalStepUnchanged(paths);
        assertNull(paths.activePath(sessionA(), studentA), "归档后无进行中路径");
    }

    private void assertTerminalStepUnchanged(LearningPathService paths) {
        String read = "SELECT done FROM learning_path_items WHERE id = " + itemId;
        long before = DbFixture.queryLong(read);
        BusinessException late = assertThrows(BusinessException.class,
                () -> paths.markItemDone(sessionA(), itemId, before == 0));
        assertEquals("BIZ-003", late.getErrorCode());
        assertEquals(before, DbFixture.queryLong(read));
    }

    // ------------------------------------------------------------ 断言助手

    private static void assertAuth003(Runnable action, String label) {
        SkillMatchException ex = assertThrows(SkillMatchException.class,
                action::run, label + " 未登录");
        assertEquals("AUTH-003", ex.getErrorCode(), label + " 错误码 AUTH-003");
        assertTrue(ex.getMessage().contains("请先登录"), "AUTH-003 文案: " + ex.getMessage());
    }

    private static void assertAuth004(Runnable action, String label) {
        AuthorizationException ex = assertThrows(AuthorizationException.class,
                action::run, label + " 功能级拒绝");
        assertEquals("AUTH-004", ex.getErrorCode(), label + " 错误码 AUTH-004");
        assertTrue(ex.getMessage().contains("没有权限"), "AUTH-004 文案: " + ex.getMessage());
    }

    private static void assertAuth005(Runnable action, String label) {
        AuthorizationException ex = assertThrows(AuthorizationException.class,
                action::run, label + " 数据级拒绝");
        assertEquals("AUTH-005", ex.getErrorCode(), label + " 错误码 AUTH-005");
        assertTrue(ex.getMessage().contains("没有权限查看该学生"),
                "AUTH-005 文案: " + ex.getMessage());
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
        return new Session(userA, "t-lpstu", Role.STUDENT, "路径甲");
    }

    private static Session sessionB() {
        return new Session(userB, "t-lpoth", Role.STUDENT, "路径乙");
    }

    private static Session teacherSession() {
        return new Session(teacherUser, "t-lptea", Role.ADVISOR, "路径师");
    }

    private static Session adminSession() {
        return new Session(adminUser, "t-lpadmin", Role.ADMIN, "路径管");
    }
}