package com.dgut.skillmatch.service;

import com.dgut.skillmatch.DbFixture;
import com.dgut.skillmatch.config.AppConfig;
import com.dgut.skillmatch.database.ConnectionManager;
import com.dgut.skillmatch.database.TransactionManager;
import com.dgut.skillmatch.exception.AuthenticationException;
import com.dgut.skillmatch.exception.AuthorizationException;
import com.dgut.skillmatch.exception.BusinessException;
import com.dgut.skillmatch.exception.SkillMatchException;
import com.dgut.skillmatch.exception.ValidationException;
import com.dgut.skillmatch.model.JobStatus;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.model.UserStatus;
import com.dgut.skillmatch.repository.AuditLogDao;
import com.dgut.skillmatch.repository.CareerPreferenceDao;
import com.dgut.skillmatch.repository.CertificateDao;
import com.dgut.skillmatch.repository.ExperienceDao;
import com.dgut.skillmatch.repository.JobCategoryDao;
import com.dgut.skillmatch.repository.JobDao;
import com.dgut.skillmatch.repository.JobInterestDao;
import com.dgut.skillmatch.repository.JobMajorDao;
import com.dgut.skillmatch.repository.JobSkillDao;
import com.dgut.skillmatch.repository.MajorDao;
import com.dgut.skillmatch.repository.MatchResultDao;
import com.dgut.skillmatch.repository.ProjectDao;
import com.dgut.skillmatch.repository.RecommendationRunDao;
import com.dgut.skillmatch.repository.SkillDao;
import com.dgut.skillmatch.repository.StudentDao;
import com.dgut.skillmatch.repository.StudentSkillDao;
import com.dgut.skillmatch.repository.UserDao;
import com.dgut.skillmatch.util.JsonUtils;
import com.dgut.skillmatch.util.PasswordHasher;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.RecordComponent;
import java.sql.PreparedStatement;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 11.2 其余权限用例(2.4/2.2 之外的补充面):
 * - 登录:禁用 AUTH-002 / 错口令 AUTH-001 / 成功返回会话;
 * - 推荐服务:间接 runId 越权(AUTH-005)、runId 不存在(VAL)、
 *   老师代生成审计(RECOMMENDATION_GENERATE)、授权撤回立即失效;
 * - 用户管理(E.21):非管理员 AUTH-004、未登录 AUTH-003、
 *   不能修改自己状态、启停审计 USER_ENABLE/USER_DISABLE;
 * - 岗位:管理维护仅 ADMIN、DRAFT 对学生隐藏对管理员可见;
 * - 收藏与意向(E.12/E.22):写仅学生本人,读 STUDENT/ADMIN,未登录 003;
 * - 联系方式不外露(Student/StudentListItem/ProfileView 组件无 phone/email);
 * - updateShareFlag 仅本人。
 */
class AccessServiceAdditionalCasesTest {

    /** 测试口令(测试数据,非真实凭据)。 */
    private static final String TEST_PW = "Acpw-123456";

    private static long userA;
    private static long studentA;
    private static long userB;
    private static long userC;
    private static long teacherUser;
    private static long adminUser;
    private static long targetUser;
    private static long disabledUser;
    private static long presetRunId;

    @BeforeAll
    static void seedFixture() {
        DbFixture.wipeTestRows();
        userA = DbFixture.insertTestUser("t-acstu", Role.STUDENT, "补充甲");
        studentA = DbFixture.insertTestStudent(userA, "202442339301", "补充甲", true);
        DbFixture.insertTestStudentSkill(studentA, 1, 4);
        userB = DbFixture.insertTestUser("t-acothe", Role.STUDENT, "补充乙");
        DbFixture.insertTestStudent(userB, "202442339302", "补充乙", true);
        userC = DbFixture.insertTestUser("t-acnos", Role.STUDENT, "补充丙");
        DbFixture.insertTestStudent(userC, "202442339303", "补充丙", false);
        teacherUser = DbFixture.insertTestUser("t-actea", Role.ADVISOR, "补充师");
        adminUser = DbFixture.insertTestUser("t-acadmin", Role.ADMIN, "补充管");
        targetUser = DbFixture.insertTestUser("t-actar", Role.STUDENT, "启停靶");
        disabledUser = DbFixture.insertTestUser("t-acdis", Role.STUDENT, "补充禁");
        setPasswordHash("t-acstu", TEST_PW);
        setPasswordHash("t-acdis", TEST_PW);
        DbFixture.setUserStatusRaw(disabledUser, UserStatus.DISABLED);
        // 预生成一次推荐(本人),后续越权/失效用例复用 runId。
        presetRunId = recommendationService().generate(sessionA(), studentA).runId();
        assertTrue(presetRunId > 0, "预生成推荐运行应有 runId");
    }

    @AfterAll
    static void cleanUp() {
        DbFixture.wipeTestRows();
    }

    // ------------------------------------------------------------ 登录

    @Test
    @DisplayName("登录:禁用 AUTH-002 / 错口令与未知用户 AUTH-001 / 正确口令返回会话")
    void loginDisabledAndWrongPassword() {
        AuthService auth = authService();
        AuthenticationException disabled = assertThrows(AuthenticationException.class,
                () -> auth.login("t-acdis", TEST_PW), "禁用账号登录被拒");
        assertEquals("AUTH-002", disabled.getErrorCode(), "禁用账号提示 AUTH-002");
        assertTrue(disabled.getMessage().contains("禁用"), "AUTH-002 文案: " + disabled.getMessage());
        assertAuth001("t-acstu", "Wrong-Pw-123", "错误口令");
        assertAuth001("不存在的用户名x", TEST_PW, "未知用户");
        Session ok = auth.login("t-acstu", TEST_PW);
        assertEquals(userA, ok.userId(), "成功登录返回本人会话");
        assertEquals(Role.STUDENT, ok.role());
        assertEquals("t-acstu", ok.username());
    }

    private static void assertAuth001(String username, String password, String label) {
        AuthenticationException ex = assertThrows(AuthenticationException.class,
                () -> authService().login(username, password), label + " 应拒");
        assertEquals("AUTH-001", ex.getErrorCode(), label + " 统一 AUTH-001");
        assertTrue(ex.getMessage().contains("账号或密码错误"),
                "AUTH-001 不泄露用户是否存在: " + ex.getMessage());
    }

    // ------------------------------------------------------------ 推荐间接越权

    @Test
    @DisplayName("间接 runId 越权:其他学生 AUTH-005 / 未登录 AUTH-003 / 不存在 VAL")
    void recommendationIndirectRunBypass() {
        RecommendationService rec = recommendationService();
        SkillMatchException other = assertThrows(SkillMatchException.class,
                () -> rec.getMatchDetail(sessionB(), presetRunId, 1L),
                "其他学生借 runId 看推荐详情应被拒");
        assertEquals("AUTH-005", other.getErrorCode(), "间接 runId 越权按数据级拒绝");
        assertThrows(AuthenticationException.class,
                () -> rec.getMatchDetail(null, presetRunId, 1L), "未登录 AUTH-003");
        ValidationException missing = assertThrows(ValidationException.class,
                () -> rec.getMatchDetail(sessionA(), 999_999L, 1L), "runId 不存在");
        assertTrue(missing.getMessage().contains("推荐记录不存在"),
                "runId 不存在文案: " + missing.getMessage());
        assertThrows(ValidationException.class,
                () -> rec.getRunResults(sessionB(), 999_999L), "getRunResults 同样校验存在性");
        // 本人与管理员按 run.studentId 走 READ 放行
        assertEquals(10, rec.getRunResults(sessionA(), presetRunId).size(),
                "本人看全部 Top-N 结果");
        assertEquals(1L, rec.getMatchDetail(sessionA(), presetRunId, 1L).jobId(),
                "本人在 run 内看单岗位详情");
        assertEquals(10, rec.getRunResults(adminSession(), presetRunId).size(),
                "管理员 READ 放行");
        // 老师(已授权 share=1)READ 放行
        assertEquals(10, rec.getRunResults(teacherSession(), presetRunId).size(),
                "已授权老师 READ 放行");
        // 学生本人再次生成:runId 递增(ST-01 基础断言)
        long second = rec.generate(sessionA(), studentA).runId();
        assertTrue(second > presetRunId, "再次生成 runId 递增: " + second + " > " + presetRunId);
    }

    @Test
    @DisplayName("老师代生成推荐:放行并审计 RECOMMENDATION_GENERATE(operatorRole=ADVISOR)")
    void teacherGenerateAudited() {
        RecommendationService rec = recommendationService();
        long before = DbFixture.count("audit_logs",
                "WHERE action = 'RECOMMENDATION_GENERATE' AND entity_id = " + studentA);
        RecommendationService.GenerationResult result =
                rec.generate(teacherSession(), studentA);
        assertTrue(result.runId() > 0, "老师代生成应放行");
        org.junit.jupiter.api.Assertions.assertNull(result.algorithmVersion());
        assertTrue(result.results().stream().allMatch(r -> r.insights().effectiveVersion() == null));
        assertTrue(rec.listRuns(teacherSession(), studentA).stream().allMatch(r -> r.algorithmVersion() == null));
        assertTrue(rec.getRunResults(teacherSession(), result.runId()).stream()
                .noneMatch(r -> r.explanationJson().contains("recommendationPolicy")));
        assertEquals(before + 1, DbFixture.count("audit_logs",
                        "WHERE action = 'RECOMMENDATION_GENERATE' AND entity_id = " + studentA),
                "代生成恰有一条审计");
        Map<String, Object> detail = JsonUtils.readMap(DbFixture.queryString(
                "SELECT detail FROM audit_logs WHERE action = 'RECOMMENDATION_GENERATE'"
                        + " AND entity_id = " + studentA + " ORDER BY id DESC LIMIT 1"));
        assertEquals("ADVISOR", detail.get("operatorRole"), "操作者角色进 detail");
        assertEquals("GENERATE_RECOMMENDATION", detail.get("action"), "action 进 detail");
        assertEquals(studentA, ((Number) detail.get("studentId")).longValue(),
                "目标学生进 detail");
        assertEquals("student", DbFixture.queryString(
                "SELECT entity_type FROM audit_logs WHERE action = 'RECOMMENDATION_GENERATE'"
                        + " AND entity_id = " + studentA + " ORDER BY id DESC LIMIT 1"),
                "实体类型 student");
    }

    @Test
    @DisplayName("授权撤回立即生效:share=0 后老师同 runId 也 AUTH-005")
    void shareRevocationTakesEffectImmediately() {
        RecommendationService rec = recommendationService();
        assertEquals(10, rec.getRunResults(teacherSession(), presetRunId).size(),
                "授权(share=1)时老师可读");
        try {
            DbFixture.setShareFlag(studentA, false);
            AuthorizationException denied = assertThrows(AuthorizationException.class,
                    () -> rec.getRunResults(teacherSession(), presetRunId),
                    "撤回后立即失效");
            assertEquals("AUTH-005", denied.getErrorCode(), "撤回后数据级拒绝");
            assertThrows(AuthorizationException.class,
                    () -> new StudentServiceFactory().profileView(teacherSession(), studentA),
                    "老师查看档案同样立即失效");
        } finally {
            DbFixture.setShareFlag(studentA, true);
        }
        assertEquals(10, rec.getRunResults(teacherSession(), presetRunId).size(),
                "恢复授权后老师重新可读");
    }

    // ------------------------------------------------------------ 用户管理(E.21)

    @Test
    @DisplayName("用户管理:非管理员 AUTH-004 / 未登录 AUTH-003 / 管理员放行")
    void userAdminFunctionsBlockedForNonAdmins() {
        UserService users = userService();
        assertAuth004(() -> users.listUsers(teacherSession(), null, null, null), "老师");
        assertAuth004(() -> users.listUsers(sessionA(), null, null, null), "学生");
        assertAuth003(() -> users.listUsers(null, null, null, null), "未登录");
        assertTrue(users.listUsers(adminSession(), null, null, null).size() >= 7,
                "管理员列表包含种子用户(种子 7 人)");
    }

    @Test
    @DisplayName("启停账号:不能修改自己 / 必选状态 / 用户不存在 / 已是目标状态")
    void selfAndInvalidStatusChangesBlocked() {
        UserService users = userService();
        ValidationException self = assertThrows(ValidationException.class,
                () -> users.setUserStatus(adminSession(), adminUser, UserStatus.DISABLED),
                "不能修改自己账号的状态");
        assertTrue(self.getMessage().contains("自己"), "自改文案: " + self.getMessage());
        ValidationException nullStatus = assertThrows(ValidationException.class,
                () -> users.setUserStatus(adminSession(), targetUser, null), "状态必选");
        assertTrue(nullStatus.getMessage().contains("目标状态"),
                "状态必选文案: " + nullStatus.getMessage());
        ValidationException missing = assertThrows(ValidationException.class,
                () -> users.setUserStatus(adminSession(), 999_999L, UserStatus.DISABLED),
                "目标用户须存在");
        assertTrue(missing.getMessage().contains("用户不存在"),
                "不存在文案: " + missing.getMessage());
        ValidationException same = assertThrows(ValidationException.class,
                () -> users.setUserStatus(adminSession(), targetUser, UserStatus.ACTIVE),
                "已是目标状态幂等拒绝");
        assertTrue(same.getMessage().contains("已是目标状态"),
                "同状态文案: " + same.getMessage());
    }

    @Test
    @DisplayName("启停审计:USER_DISABLE / USER_ENABLE 同事务,detail 带 operatorRole=ADMIN")
    void disableEnableAudited() {
        UserService users = userService();
        long disableBefore = DbFixture.count("audit_logs",
                "WHERE action = 'USER_DISABLE' AND entity_id = " + targetUser);
        users.setUserStatus(adminSession(), targetUser, UserStatus.DISABLED);
        assertEquals(disableBefore + 1, DbFixture.count("audit_logs",
                        "WHERE action = 'USER_DISABLE' AND entity_id = " + targetUser),
                "禁用恰写一条审计");
        Map<String, Object> detail = JsonUtils.readMap(DbFixture.queryString(
                "SELECT detail FROM audit_logs WHERE action = 'USER_DISABLE'"
                        + " AND entity_id = " + targetUser + " ORDER BY id DESC LIMIT 1"));
        assertEquals("ADMIN", detail.get("operatorRole"), "操作者角色进 detail");
        assertEquals("DISABLE", detail.get("action"), "action=DISABLE");
        assertEquals(targetUser, ((Number) detail.get("targetUserId")).longValue(),
                "目标用户进 detail");
        assertEquals("t-actar", detail.get("targetUsername"), "目标用户名进 detail");
        users.setUserStatus(adminSession(), targetUser, UserStatus.ACTIVE);
        assertEquals(disableBefore + 1, DbFixture.count("audit_logs",
                        "WHERE action = 'USER_ENABLE' AND entity_id = " + targetUser),
                "恢复 ACTIVE 写 USER_ENABLE 审计");
    }

    // ------------------------------------------------------------ 岗位

    @Test
    @DisplayName("岗位管理功能级:老师/学生 AUTH-004,管理员放行;DRAFT 对学生隐藏")
    void jobAdminFunctionsAndDraftVisibility() {
        JobService jobs = jobService();
        assertAuth004(() -> jobs.listAllForAdmin(teacherSession()), "老师进管理列表");
        assertAuth004(() -> jobs.listAllForAdmin(sessionA()), "学生进管理列表");
        assertAuth004(() -> jobs.publishJob(teacherSession(), 1L), "老师发布");
        assertAuth004(() -> jobs.archiveJob(sessionA(), 1L), "学生归档");
        assertAuth004(() -> jobs.deleteJob(teacherSession(), 999_999L), "老师删除");
        assertTrue(jobs.listAllForAdmin(adminSession()).size() >= 10,
                "管理员全量列表含种子岗位(J01-J13)");
        // J11 为 DRAFT:学生与老师按不存在处理,管理员可见
        ValidationException hidden = assertThrows(ValidationException.class,
                () -> jobs.getJobDetail(sessionA(), 11L), "学生看 DRAFT 岗位");
        assertTrue(hidden.getMessage().contains("岗位不存在"),
                "DRAFT 对学生隐藏: " + hidden.getMessage());
        assertThrows(ValidationException.class,
                () -> jobs.getJobDetail(teacherSession(), 11L), "DRAFT 对老师同样隐藏");
        JobService.JobDetail draft = jobs.getJobDetail(adminSession(), 11L);
        assertEquals(JobStatus.DRAFT, draft.job().status(), "管理员可见 DRAFT");
        JobService.JobDetail published = jobs.getJobDetail(sessionA(), 1L);
        assertEquals(1L, published.job().id(), "学生可见已发布岗位 J01");
        assertTrue(!published.skills().isEmpty(), "详情带技能要求列表");
        assertAuth003(() -> jobs.getJobDetail(null, 1L), "未登录看岗位");
    }

    // ------------------------------------------------------------ 收藏与意向

    @Test
    @DisplayName("收藏与意向:写仅学生本人(老师/管理员 AUTH-004),重复收藏 BIZ-004,DRAFT BIZ-003")
    void favoriteAndIntentionPermissions() {
        JobInterestService interests = interestService();
        assertAuth004(() -> interests.addFavorite(teacherSession(), 1L), "老师收藏");
        assertAuth004(() -> interests.addFavorite(adminSession(), 1L), "管理员收藏");
        assertAuth004(() -> interests.submitIntention(teacherSession(), 2L, "备注"), "老师意向");
        assertAuth004(() -> interests.withdrawIntention(adminSession(), 2L), "管理员撤回");
        interests.addFavorite(sessionA(), 1L);
        BusinessException duplicate = assertThrows(BusinessException.class,
                () -> interests.addFavorite(sessionA(), 1L), "重复收藏");
        assertEquals("BIZ-004", duplicate.getErrorCode());
        assertTrue(duplicate.getMessage().contains("已收藏"),
                "重复收藏文案: " + duplicate.getMessage());
        BusinessException draft = assertThrows(BusinessException.class,
                () -> interests.addFavorite(sessionA(), 11L), "DRAFT 岗位不可收藏");
        assertEquals("BIZ-003", draft.getErrorCode(), "非 PUBLISHED 状态不允许");
        interests.removeFavorite(sessionA(), 1L);
        // 意向提交与撤回(本人)
        interests.submitIntention(sessionA(), 2L, "有意向投递");
        interests.withdrawIntention(sessionA(), 2L);
    }

    @Test
    @DisplayName("意向列表权限:本人/管理员放行,老师 AUTH-004,其他学生 AUTH-005,未登录 AUTH-003")
    void interestListPermissionMatrix() {
        JobInterestService interests = interestService();
        interests.addFavorite(sessionA(), 3L);
        interests.addFavorite(sessionA(), 4L);
        assertTrue(interests.listInterests(sessionA(), studentA).size() >= 2,
                "本人看自己的收藏列表");
        assertEquals(2, interests.listInterests(adminSession(), studentA).size(),
                "管理员 READ 放行");
        assertAuth004(() -> interests.listInterests(teacherSession(), studentA), "老师(功能级拒绝)");
        assertAuth005(() -> interests.listInterests(sessionB(), studentA), "其他学生");
        assertAuth003(() -> interests.listInterests(null, studentA), "未登录");
        assertAuth004(() -> interests.listAllForAdmin(teacherSession()), "老师进管理总览");
        assertTrue(interests.listAllForAdmin(adminSession()).size() >= 2, "管理员总览放行");
        assertAuth004(() -> interests.getInterestState(teacherSession(), 1L), "老师查按钮状态");
        JobInterestService.InterestState state = interests.getInterestState(sessionA(), 3L);
        assertTrue(state.favorited(), "3 号岗位已收藏");
        assertFalse(state.intended(), "未提交意向");
    }

    // ------------------------------------------------------------ 联系方式不外露

    @Test
    @DisplayName("联系方式不外露:学生侧视图组件无 phone/email")
    void profileContactInfoNotExposed() {
        assertRecordHasNoContact(StudentDao.StudentListItem.class, "辅导员学生列表项");
        assertRecordHasNoContact(com.dgut.skillmatch.model.Student.class, "学生档案 record");
        assertRecordHasNoContact(StudentService.ProfileView.class, "学生画像视图");
        assertRecordHasNoContact(JobInterestService.InterestState.class, "意向状态 record");
        assertRecordHasNoContact(RecommendationService.GenerationResult.class, "推荐结果 record");
    }

    // ------------------------------------------------------------ 授权开关

    @Test
    @DisplayName("updateShareFlag 仅本人:只改自己的开关,不影响他人")
    void updateShareFlagOnlyOwnStudent() {
        StudentService svc = new StudentServiceFactory().create();
        svc.updateShareFlag(sessionA(), false);
        assertEquals(0, DbFixture.queryLong("SELECT share_with_advisor FROM students"
                + " WHERE id = " + studentA), "本人关掉自己的开关");
        svc.updateShareFlag(sessionB(), false);
        assertEquals(0, DbFixture.queryLong("SELECT share_with_advisor FROM students"
                + " WHERE id = " + studentA), "B 改自己的开关不影响甲");
        svc.updateShareFlag(sessionA(), true);
        svc.updateShareFlag(sessionB(), true);
        assertEquals(1, DbFixture.queryLong("SELECT share_with_advisor FROM students"
                + " WHERE id = " + studentA), "恢复后开关回到开");
    }

    // ------------------------------------------------------------ 断言助手

    private static void assertRecordHasNoContact(Class<?> recordType, String label) {
        for (RecordComponent component : recordType.getRecordComponents()) {
            String name = component.getName().toLowerCase();
            assertFalse(name.contains("phone") || name.contains("email")
                            || name.contains("mobile"),
                    label + " 不应暴露联系方式字段,实际有: " + component.getName());
        }
    }

    private static void assertAuth003(Runnable action, String label) {
        AuthenticationException ex = assertThrows(AuthenticationException.class,
                action::run, label + " 未登录");
        assertEquals("AUTH-003", ex.getErrorCode(), label + " 错误码 AUTH-003");
    }

    private static void assertAuth004(Runnable action, String label) {
        AuthorizationException ex = assertThrows(AuthorizationException.class,
                action::run, label + " 功能级拒绝");
        assertEquals("AUTH-004", ex.getErrorCode(), label + " 错误码 AUTH-004");
    }

    private static void assertAuth005(Runnable action, String label) {
        AuthorizationException ex = assertThrows(AuthorizationException.class,
                action::run, label + " 数据级拒绝");
        assertEquals("AUTH-005", ex.getErrorCode(), label + " 错误码 AUTH-005");
    }

    private static void setPasswordHash(String username, String plain) {
        String hash = PasswordHasher.hash(plain);
        DbFixture.manager().withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE users SET password_hash = ? WHERE username = ?")) {
                ps.setString(1, hash);
                ps.setString(2, username);
                ps.executeUpdate();
            }
        });
    }

    // ------------------------------------------------------------ 装配

    private static AuthService authService() {
        ConnectionManager m = DbFixture.manager();
        return new AuthService(new UserDao(m), new StudentDao(m), new TransactionManager(m));
    }

    private static UserService userService() {
        ConnectionManager m = DbFixture.manager();
        return new UserService(accessService(), new TransactionManager(m),
                new UserDao(m), new AuditLogDao(m));
    }

    private static JobService jobService() {
        ConnectionManager m = DbFixture.manager();
        return new JobService(accessService(), new TransactionManager(m), new JobDao(m),
                new JobSkillDao(m), new JobMajorDao(m), new JobCategoryDao(m),
                new SkillDao(m), new AuditLogDao(m));
    }

    private static JobInterestService interestService() {
        ConnectionManager m = DbFixture.manager();
        return new JobInterestService(accessService(), new TransactionManager(m),
                new JobDao(m), new JobInterestDao(m), new StudentDao(m));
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
        return new Session(userA, "t-acstu", Role.STUDENT, "补充甲");
    }

    private static Session sessionB() {
        return new Session(userB, "t-acothe", Role.STUDENT, "补充乙");
    }

    private static Session teacherSession() {
        return new Session(teacherUser, "t-actea", Role.ADVISOR, "补充师");
    }

    private static Session adminSession() {
        return new Session(adminUser, "t-acadmin", Role.ADMIN, "补充管");
    }

    /** StudentService 的 11 参装配(仅本类需要的少量入口用)。 */
    private static final class StudentServiceFactory {

        StudentService create() {
            ConnectionManager m = DbFixture.manager();
            UserDao userDao = new UserDao(m);
            StudentDao studentDao = new StudentDao(m);
            return new StudentService(new AccessService(userDao, studentDao),
                    new TransactionManager(m), studentDao, new MajorDao(m),
                    new StudentSkillDao(m), new SkillDao(m), new ProjectDao(m),
                    new ExperienceDao(m), new CertificateDao(m), new CareerPreferenceDao(m),
                    new JobCategoryDao(m), new AuditLogDao(m));
        }

        StudentService.ProfileView profileView(Session session, long studentId) {
            return create().getProfileView(session, studentId);
        }
    }
}