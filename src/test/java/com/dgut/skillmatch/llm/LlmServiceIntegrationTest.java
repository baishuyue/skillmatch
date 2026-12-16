package com.dgut.skillmatch.llm;

import com.dgut.skillmatch.DbFixture;
import com.dgut.skillmatch.config.LlmConfig;
import com.dgut.skillmatch.database.ConnectionManager;
import com.dgut.skillmatch.database.TransactionManager;
import com.dgut.skillmatch.exception.AuthorizationException;
import com.dgut.skillmatch.exception.ValidationException;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.repository.AuditLogDao;
import com.dgut.skillmatch.repository.CertificateDao;
import com.dgut.skillmatch.repository.ExperienceDao;
import com.dgut.skillmatch.repository.JobCategoryDao;
import com.dgut.skillmatch.repository.JobDao;
import com.dgut.skillmatch.repository.JobSkillDao;
import com.dgut.skillmatch.repository.LlmLogDao;
import com.dgut.skillmatch.repository.MajorDao;
import com.dgut.skillmatch.repository.MatchResultDao;
import com.dgut.skillmatch.repository.ProjectDao;
import com.dgut.skillmatch.repository.RecommendationRunDao;
import com.dgut.skillmatch.repository.SkillDao;
import com.dgut.skillmatch.repository.StudentDao;
import com.dgut.skillmatch.repository.StudentSkillDao;
import com.dgut.skillmatch.repository.UserDao;
import com.dgut.skillmatch.service.AccessService;
import com.dgut.skillmatch.service.Session;
import com.dgut.skillmatch.util.JsonUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 11.2 LlmService 集成用例(skillmatch_test 库,手写测试替身 FakeLlmClient,
 * 无 Mockito、不发网)。覆盖:
 * - AC-19a 真实调用留痕:学生本人只记 llm_logs(SELF);老师 COACH / 管理员 TEST
 *   代生成 → AI_ASSIST 审计(detail 含 operatorRole)与 llm_logs 同事务;
 * - AC-19b 未配置 LLM:本地回退不写 llm_logs、不写审计(GAP-08 口径);
 * - LLM-002 网络失败 → FAILED 留痕 + 本地模板;输出不合法(含信息回流)→
 *   LLM-003 FALLBACK 留痕 + 本地模板;
 * - 每日限额拒绝;未授权老师 AUTH-005 且不触达远端;
 * - 参数校验(task null / 问题长度 / JOB_QA 问题 / MATCH_EXPLAIN 双参 /
 *   非 JOB_QA 岗位 / run 归属);F.3 提示词脱敏。
 */
class LlmServiceIntegrationTest {

    /** F.5 校验可通过的模型输出(7 键完整)。 */
    private static final String VALID_OUTPUT = """
            {
              "summary": "画像与目标岗位的匹配度中等,建议优先补齐中间件实践。",
              "strengths": ["Java 基础"],
              "gaps": ["Redis 实践不足"],
              "learningPlan": ["两周内补齐 Redis 基础"],
              "interviewQuestions": ["讲一讲缓存穿透与雪崩"],
              "resumeTips": ["项目描述补充可量化结果"],
              "disclaimer": "以上建议仅供参考,不构成录用承诺。"
            }
            """;

    /** ready=true 的配置(远端指向不存在的地址也无妨:Fake 不发网)。 */
    private static final LlmConfig READY = new LlmConfig(true,
            "http://127.0.0.1:9/v1", "test-key", "test-model", 8, 20);

    private static long studentUser;
    private static long studentId;
    private static long teacherUser;
    private static long adminUser;

    @BeforeAll
    static void seedFixture() {
        DbFixture.wipeTestRows();
        studentUser = DbFixture.insertTestUser("t-llmstu", Role.STUDENT, "学生甲");
        studentId = DbFixture.insertTestStudent(studentUser, "202442339001", "学生甲", true);
        teacherUser = DbFixture.insertTestUser("t-llmtea", Role.ADVISOR, "老师甲");
        adminUser = DbFixture.insertTestUser("t-llmadmin", Role.ADMIN, "管理员甲");
        DbFixture.insertTestStudentSkill(studentId, 1, 4);
    }

    @AfterAll
    static void cleanUp() {
        DbFixture.wipeTestRows();
    }

    // ------------------------------------------------------------ 测试替身

    /** 手写替身:可预设返回内容或抛 LlmException,并捕获提示词。 */
    private static final class FakeLlmClient implements LlmClient {
        private final String content;
        private final LlmException failure;
        private String lastSystemPrompt;
        private String lastUserPrompt;
        private int callCount;

        FakeLlmClient(String content, LlmException failure) {
            this.content = content;
            this.failure = failure;
        }

        @Override
        public String name() {
            return "test-model";
        }

        @Override
        public Completion complete(String systemPrompt, String userPrompt) throws LlmException {
            callCount++;
            lastSystemPrompt = systemPrompt;
            lastUserPrompt = userPrompt;
            if (failure != null) {
                throw failure;
            }
            return new Completion(content, 10, 20);
        }

        int callCount() {
            return callCount;
        }

        String lastUserPrompt() {
            return lastUserPrompt;
        }

        String lastSystemPrompt() {
            return lastSystemPrompt;
        }
    }

    // ------------------------------------------------------------ 装配与会话

    private static LlmService buildService(LlmConfig config, LlmClient client) {
        return buildService(config::ready, () -> config.ready() ? client : null, config.dailyLimit());
    }

    private static LlmService buildService(java.util.function.BooleanSupplier enabled,
                                           java.util.function.Supplier<LlmClient> client, int dailyLimit) {
        ConnectionManager m = DbFixture.manager();
        UserDao userDao = new UserDao(m);
        StudentDao studentDao = new StudentDao(m);
        AccessService access = new AccessService(userDao, studentDao);
        return new LlmService(access, new TransactionManager(m), enabled,
                client, dailyLimit, new LocalFallbackLlmClient(), studentDao, userDao, new MajorDao(m),
                new SkillDao(m), new StudentSkillDao(m), new ProjectDao(m),
                new ExperienceDao(m), new CertificateDao(m), new JobDao(m),
                new JobCategoryDao(m), new JobSkillDao(m), new RecommendationRunDao(m),
                new MatchResultDao(m), new LlmLogDao(m), new AuditLogDao(m));
    }

    private static LlmAdvice confirmed(LlmService svc, Session session, long id, AiTask task,
                                       Long runId, Long jobId, String question) {
        return svc.prepare(session, id, task, runId, jobId, question).sendConfirmed(session);
    }

    @Test
    void localOrPreviewDoesNotCallAndConfirmedSnapshotIsSingleUse() {
        FakeLlmClient fake = new FakeLlmClient(VALID_OUTPUT, null);
        LlmService service = buildService(READY, fake);
        Session session = studentSession();
        long before = logsOf(studentUser);
        assertTrue(service.generate(session, studentId, AiTask.JOB_QA, null, null, "求职建议").fallback());
        assertThrows(ValidationException.class, () -> service.prepare(session, studentId, AiTask.JOB_QA,
                null, null, "sk-syntheticKeyOnly"));
        var preview = service.prepare(session, studentId, AiTask.JOB_QA, null, null,
                "学生甲 t-llmstu 202442339001 a@example.test 怎么准备面试？");
        assertEquals(0, fake.callCount());
        assertEquals(before, logsOf(studentUser));
        assertTrue(preview.text().contains("怎么准备面试"));
        assertFalse(preview.text().contains("学生甲"));
        assertFalse(preview.text().contains("202442339001"));
        assertFalse(preview.text().contains("t-llmstu"));
        assertFalse(preview.text().contains("a@example.test"));
        assertThrows(ValidationException.class, () -> preview.sendConfirmed(studentSession()));
        assertFalse(preview.sendConfirmed(session).fallback());
        assertEquals(preview.text(), fake.lastUserPrompt());
        assertThrows(ValidationException.class, () -> preview.sendConfirmed(session));
        assertEquals(1, fake.callCount());
        assertEquals(before + 1, logsOf(studentUser));
    }

    @Test
    void disablingBetweenPreviewAndConfirmationStopsRequestWithoutLog() {
        FakeLlmClient fake = new FakeLlmClient(VALID_OUTPUT, null);
        var enabled = new java.util.concurrent.atomic.AtomicBoolean(true);
        LlmService service = buildService(enabled::get, () -> enabled.get() ? fake : null, 20);
        Session session = studentSession();
        var preview = service.prepare(session, studentId, AiTask.JOB_QA, null, null, "怎么准备面试？");
        assertTrue(preview.available());
        long before = logsOf(studentUser);
        enabled.set(false);
        assertFalse(preview.available());
        assertEquals("LLM-001", preview.sendConfirmed(session).fallbackCode());
        assertEquals(0, fake.callCount());
        assertEquals(before, logsOf(studentUser));
    }

    @Test
    void teacherCannotForwardStudentProfileOrBypassRevokedPermission() {
        FakeLlmClient fake = new FakeLlmClient(VALID_OUTPUT, null);
        LlmService service = buildService(READY, fake);
        Session session = teacherSession();
        var preview = service.prepare(session, studentId, AiTask.JOB_QA, null, null, "怎么准备面试？");
        assertFalse(preview.text().contains("技能自评"));
        DbFixture.setShareFlag(studentId, false);
        try {
            assertThrows(AuthorizationException.class, () -> preview.sendConfirmed(session));
            assertEquals(0, fake.callCount());
        } finally {
            DbFixture.setShareFlag(studentId, true);
        }
    }

    private static Session studentSession() {
        return new Session(studentUser, "t-llmstu", Role.STUDENT, "学生甲");
    }

    private static Session teacherSession() {
        return new Session(teacherUser, "t-llmtea", Role.ADVISOR, "老师甲");
    }

    private static Session adminSession() {
        return new Session(adminUser, "t-llmadmin", Role.ADMIN, "管理员甲");
    }

    // ------------------------------------------------------------ 查询助手

    private static long logsOf(long userId) {
        return DbFixture.count("llm_logs", "WHERE user_id = " + userId);
    }

    private static long auditsOf(long userId) {
        return DbFixture.count("audit_logs", "WHERE user_id = " + userId);
    }

    /** 该用户最新一条 llm_logs:[scene, status, error_code, model]。 */
    private static String[] latestLlmLog(long userId) {
        return DbFixture.manager().withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT scene, status, error_code, model FROM llm_logs"
                            + " WHERE user_id = ? ORDER BY id DESC LIMIT 1")) {
                ps.setLong(1, userId);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    return new String[]{rs.getString(1), rs.getString(2),
                            rs.getString(3), rs.getString(4)};
                }
            }
        });
    }

    /** 该用户最新一条审计 detail(JSON 反序列化)。 */
    private static Map<String, Object> latestAuditDetail(long userId) {
        String json = DbFixture.manager().withConn(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT detail FROM audit_logs WHERE user_id = ?"
                            + " ORDER BY id DESC LIMIT 1")) {
                ps.setLong(1, userId);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    return rs.getString(1);
                }
            }
        });
        return JsonUtils.readMap(json);
    }

    // ------------------------------------------------------------ AC-19a 留痕

    @Test
    @DisplayName("AC-19a 学生本人真实调用:只记 llm_logs(SELF/SUCCESS),不写审计")
    void studentSelfUseLogsLlmOnly() {
        FakeLlmClient fake = new FakeLlmClient(VALID_OUTPUT, null);
        LlmService svc = buildService(READY, fake);
        long logsBefore = logsOf(studentUser);
        long auditsBefore = auditsOf(studentUser);
        LlmAdvice advice = confirmed(svc, studentSession(), studentId,
                AiTask.JOB_QA, null, null, "实习期间如何准备转正?");
        assertFalse(advice.fallback(), "真实调用成功返回模型内容");
        assertEquals(logsBefore + 1, logsOf(studentUser), "本人使用记一条 llm_logs");
        assertEquals(auditsBefore, auditsOf(studentUser), "本人使用不写审计(E.15)");
        String[] log = latestLlmLog(studentUser);
        assertEquals("SELF", log[0], "场景 SELF");
        assertEquals("SUCCESS", log[1], "状态 SUCCESS");
        assertEquals("test-model", log[3], "model 记录配置模型名");
        assertEquals(1, fake.callCount(), "恰好一次远端调用");
    }

    @Test
    @DisplayName("AC-19a 老师代生成(已授权):AI_ASSIST 审计(operatorRole=ADVISOR)+ 老师 llm_logs(COACH)")
    void advisorCoachGeneratesAuditAndLlmLog() {
        FakeLlmClient fake = new FakeLlmClient(VALID_OUTPUT, null);
        LlmService svc = buildService(READY, fake);
        long logsBefore = logsOf(teacherUser);
        long auditsBefore = auditsOf(teacherUser);
        LlmAdvice advice = confirmed(svc, teacherSession(), studentId,
                AiTask.JOB_QA, null, null, "该学生的求职准备建议?");
        assertFalse(advice.fallback());
        assertEquals(logsBefore + 1, logsOf(teacherUser), "代生成记老师名下 llm_logs");
        assertEquals(auditsBefore + 1, auditsOf(teacherUser), "代生成写一条审计");
        String[] log = latestLlmLog(teacherUser);
        assertEquals("COACH", log[0], "老师代生成场景 COACH");
        assertEquals("SUCCESS", log[1]);
        Map<String, Object> detail = latestAuditDetail(teacherUser);
        assertEquals("AI_ASSIST", detail.get("action"), "审计动作 AI_ASSIST");
        assertEquals("ADVISOR", detail.get("operatorRole"), "操作者角色进审计明细");
        assertEquals(studentId, ((Number) detail.get("studentId")).longValue(),
                "审计关联目标学生");
        assertEquals("JOB_QA", detail.get("task"), "审计记录 AI 任务");
        assertEquals(Boolean.FALSE, detail.get("fallback"), "成功调用 fallback=false");
    }

    @Test
    @DisplayName("AC-19a 管理员代生成:AI_ASSIST 审计(operatorRole=ADMIN)+ llm_logs(TEST)")
    void adminTestGeneratesAuditAndLlmLog() {
        FakeLlmClient fake = new FakeLlmClient(VALID_OUTPUT, null);
        LlmService svc = buildService(READY, fake);
        long logsBefore = logsOf(adminUser);
        long auditsBefore = auditsOf(adminUser);
        LlmAdvice advice = confirmed(svc, adminSession(), studentId,
                AiTask.JOB_QA, null, null, "管理员测试代生成?");
        assertFalse(advice.fallback());
        assertEquals(logsBefore + 1, logsOf(adminUser), "管理员名下 llm_logs");
        assertEquals(auditsBefore + 1, auditsOf(adminUser), "管理员代生成写审计");
        String[] log = latestLlmLog(adminUser);
        assertEquals("TEST", log[0], "管理员场景 TEST");
        Map<String, Object> detail = latestAuditDetail(adminUser);
        assertEquals("AI_ASSIST", detail.get("action"));
        assertEquals("ADMIN", detail.get("operatorRole"), "操作者角色 ADMIN 进审计");
        assertEquals(studentId, ((Number) detail.get("studentId")).longValue());
    }

    // ------------------------------------------------------------ AC-19b 本地回退不留痕

    @Test
    @DisplayName("AC-19b 未配置 LLM:本地不调用,不写 llm_logs、不写审计(GAP-08)")
    void notReadyFallsBackWithoutAnyLogs() {
        LlmConfig notReady = new LlmConfig(false, "", "", "", 8, 20);
        FakeLlmClient fake = new FakeLlmClient(VALID_OUTPUT, null);
        LlmService svc = buildService(notReady, fake);
        long logsBefore = logsOf(studentUser);
        long auditsBefore = auditsOf(studentUser);
        LlmAdvice advice = svc.generate(studentSession(), studentId,
                AiTask.JOB_QA, null, null, "求职准备从哪里开始?");
        assertTrue(advice.fallback(), "未配置 → 本地回退内容");
        assertEquals("LOCAL", advice.fallbackCode(), "本地建议未触发 AI");
        assertEquals(logsBefore, logsOf(studentUser), "本地回退不写 llm_logs");
        assertEquals(auditsBefore, auditsOf(studentUser), "本地回退不写审计");
        assertEquals(0, fake.callCount(), "未配置时不调用远端");
    }

    // ------------------------------------------------------------ 失败降级

    @Test
    @DisplayName("LLM-002 网络失败:本地模板 + llm_logs 记 FAILED/错误码(留痕)")
    void networkFailureDegradesToFailedLog() {
        FakeLlmClient fake = new FakeLlmClient(null,
                new LlmException("LLM-002", "连接超时"));
        LlmService svc = buildService(READY, fake);
        long logsBefore = logsOf(studentUser);
        LlmAdvice advice = confirmed(svc, studentSession(), studentId,
                AiTask.JOB_QA, null, null, "网络故障时也给建议?");
        assertTrue(advice.fallback(), "失败 → 本地模板");
        assertEquals("LLM-002", advice.fallbackCode(), "降级码透传");
        assertEquals(logsBefore + 1, logsOf(studentUser), "失败调用同样留痕 llm_logs");
        String[] log = latestLlmLog(studentUser);
        assertEquals("FAILED", log[1], "网络失败状态 FAILED");
        assertEquals("LLM-002", log[2], "错误码入日志");
    }

    @Test
    @DisplayName("输出不合法(Markdown 包裹):LLM-003 → FALLBACK 留痕 + 本地模板")
    void invalidOutputDegradesToFallbackLog() {
        FakeLlmClient fake = new FakeLlmClient(
                "```json\n{\"summary\": \"x\"}\n```", null);
        LlmService svc = buildService(READY, fake);
        long logsBefore = logsOf(studentUser);
        LlmAdvice advice = confirmed(svc, studentSession(), studentId,
                AiTask.JOB_QA, null, null, "输出不合法时给建议?");
        assertTrue(advice.fallback());
        assertEquals("LLM-003", advice.fallbackCode(), "校验失败降级码 LLM-003");
        assertEquals(logsBefore + 1, logsOf(studentUser), "降级调用留痕");
        String[] log = latestLlmLog(studentUser);
        assertEquals("FALLBACK", log[1], "输出不合法 → FALLBACK 状态");
        assertEquals("LLM-003", log[2]);
    }

    @Test
    @DisplayName("输出含学生姓名(信息回流):校验拒绝 → LLM-003 FALLBACK")
    void personalLeakInOutputDegradesToFallbackLog() {
        String leakedOutput = """
                {
                  "summary": "学生甲 与目标岗位的匹配情况。",
                  "strengths": ["Java 基础"],
                  "gaps": ["Redis"],
                  "learningPlan": ["补齐 Redis"],
                  "interviewQuestions": ["缓存问题"],
                  "resumeTips": ["量化描述"],
                  "disclaimer": "以上建议仅供参考,不构成录用承诺。"
                }
                """;
        FakeLlmClient fake = new FakeLlmClient(leakedOutput, null);
        LlmService svc = buildService(READY, fake);
        LlmAdvice advice = confirmed(svc, studentSession(), studentId,
                AiTask.JOB_QA, null, null, "输出含个人信息时?");
        assertTrue(advice.fallback(), "含学生姓名的输出被 F.5 校验拒绝");
        assertEquals("LLM-003", advice.fallbackCode());
        String[] log = latestLlmLog(studentUser);
        assertEquals("FALLBACK", log[1]);
    }

    // ------------------------------------------------------------ 限额与权限

    @Test
    @DisplayName("每日限额:dailyLimit=1 时第二次调用 VAL 拒绝(提示含次数)")
    void dailyLimitReachedRejected() {
        // 顺序无关:先清本人名下 llm_logs(守门后的定向 DELETE,仅 t- 测试行),
        // 保证本用例从零基线开始计数。
        DbFixture.manager().withConn(conn -> {
            DbFixture.guard(conn);
            try (PreparedStatement ps = conn.prepareStatement(
                    "DELETE FROM llm_logs WHERE user_id = ?")) {
                ps.setLong(1, studentUser);
                ps.executeUpdate();
            }
            return null;
        });
        LlmConfig limitOne = new LlmConfig(true,
                "http://127.0.0.1:9/v1", "test-key", "test-model", 8, 1);
        FakeLlmClient fake = new FakeLlmClient(VALID_OUTPUT, null);
        LlmService svc = buildService(limitOne, fake);
        long logsBefore = logsOf(studentUser);
        confirmed(svc, studentSession(), studentId, AiTask.JOB_QA, null, null, "第一次调用占满额度");
        assertEquals(logsBefore + 1, logsOf(studentUser));
        ValidationException ex = assertThrows(ValidationException.class,
                () -> confirmed(svc, studentSession(), studentId, AiTask.JOB_QA, null, null,
                        "第二次调用应被拒"));
        assertTrue(ex.getMessage().contains("已达上限"), "提示含上限文案: " + ex.getMessage());
        assertTrue(ex.getMessage().contains("1"), "提示含每日次数: " + ex.getMessage());
        assertEquals(logsBefore + 1, logsOf(studentUser), "被拒调用不留新痕");
    }

    @Test
    @DisplayName("老师未获学生授权(share=0):AUTH-005 拒绝且不触达远端")
    void advisorWithoutShareRejectedNoCall() {
        DbFixture.setShareFlag(studentId, false);
        try {
            FakeLlmClient fake = new FakeLlmClient(VALID_OUTPUT, null);
            LlmService svc = buildService(READY, fake);
            long logsBefore = logsOf(teacherUser);
            AuthorizationException ex = assertThrows(AuthorizationException.class,
                    () -> confirmed(svc, teacherSession(), studentId,
                            AiTask.JOB_QA, null, null, "未授权时代生成?"));
            assertEquals("AUTH-005", ex.getErrorCode(), "数据级权限错误码");
            assertEquals(0, fake.callCount(), "权限拒绝先于远端调用");
            assertEquals(logsBefore, logsOf(teacherUser), "被拒调用不写日志");
        } finally {
            DbFixture.setShareFlag(studentId, true);
        }
    }

    // ------------------------------------------------------------ 参数校验

    @Test
    @DisplayName("参数校验:问题超长 / JOB_QA 无问题 / MATCH_EXPLAIN 缺参 / 非 JOB_QA 缺岗位 / task null")
    void generateParameterValidation() {
        LlmService svc = buildService(READY, new FakeLlmClient(VALID_OUTPUT, null));
        ValidationException tooLong = assertThrows(ValidationException.class,
                () -> confirmed(svc, studentSession(), studentId, AiTask.JOB_QA,
                        null, null, "问".repeat(501)));
        assertTrue(tooLong.getMessage().contains("500"), "提示含长度上限: " + tooLong.getMessage());
        ValidationException noQuestion = assertThrows(ValidationException.class,
                () -> confirmed(svc, studentSession(), studentId, AiTask.JOB_QA,
                        null, null, "  "));
        assertTrue(noQuestion.getMessage().contains("问题"), "JOB_QA 必须带问题");
        ValidationException noRun = assertThrows(ValidationException.class,
                () -> confirmed(svc, studentSession(), studentId, AiTask.MATCH_EXPLAIN,
                        null, 1L, null));
        assertTrue(noRun.getMessage().contains("推荐结果"), "MATCH_EXPLAIN 需推荐结果");
        ValidationException noJob = assertThrows(ValidationException.class,
                () -> confirmed(svc, studentSession(), studentId, AiTask.RESUME_ADVICE,
                        null, null, null));
        assertTrue(noJob.getMessage().contains("目标岗位"), "非 JOB_QA 需选岗位");
        ValidationException noTask = assertThrows(ValidationException.class,
                () -> confirmed(svc, studentSession(), studentId, null,
                        null, null, "问题"));
        assertTrue(noTask.getMessage().contains("AI 场景"), "任务不能为空");
    }

    @Test
    @DisplayName("MATCH_EXPLAIN 的 runId 不存在:VAL 拒绝(间接 runId 归属校验)")
    void runNotFoundRejected() {
        LlmService svc = buildService(READY, new FakeLlmClient(VALID_OUTPUT, null));
        ValidationException ex = assertThrows(ValidationException.class,
                () -> confirmed(svc, studentSession(), studentId, AiTask.MATCH_EXPLAIN,
                        999_999L, 1L, null));
        assertTrue(ex.getMessage().contains("推荐记录"), "run 不存在: " + ex.getMessage());
    }

    // ------------------------------------------------------------ 提示词脱敏

    @Test
    @DisplayName("F.3 提示词脱敏:不含姓名/学号/登录名,含技能与岗位上下文")
    void promptHasNoPersonalInfo() {
        FakeLlmClient fake = new FakeLlmClient(VALID_OUTPUT, null);
        LlmService svc = buildService(READY, fake);
        confirmed(svc, studentSession(), studentId, AiTask.RESUME_ADVICE, null, 1L, null);
        String prompt = fake.lastUserPrompt();
        assertFalse(prompt.contains("学生甲"), "提示词不含学生姓名");
        assertFalse(prompt.contains("202442339001"), "提示词不含学号");
        assertFalse(prompt.contains("t-llmstu"), "提示词不含登录名");
        assertTrue(prompt.contains("Java"), "含脱敏的学生技能画像");
        assertTrue(fake.lastSystemPrompt().contains("SkillMatch"), "系统提示词为 F.2 模板");
    }
}