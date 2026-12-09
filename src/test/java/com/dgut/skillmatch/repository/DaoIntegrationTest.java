package com.dgut.skillmatch.repository;

import com.dgut.skillmatch.DbFixture;
import com.dgut.skillmatch.database.ConnectionManager;
import com.dgut.skillmatch.database.TransactionManager;
import com.dgut.skillmatch.exception.DataAccessException;
import com.dgut.skillmatch.model.EducationLevel;
import com.dgut.skillmatch.model.MatchLevel;
import com.dgut.skillmatch.model.MatchResult;
import com.dgut.skillmatch.model.RecommendationRun;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.model.Student;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * S14 仓储层集成测试(五条 DAO 约束用例,连真实 MySQL 127.0.0.1:3307/skillmatch_test):
 * 1. StudentDao.insert 返回自增主键,回读字段与入参一致(share 固定写 0);
 * 2. students.uk_students_no:不同用户重复学号,DAO 的 throws SQLException
 *    经 TransactionManager 包装为 DataAccessException 原样上抛(D.10),不被吞掉;
 * 3. fk_ss_skill(ON DELETE RESTRICT):被 student_skills 引用的技能删除被外键阻止
 *    (SkillDao 没有 delete 方法,按 DbFixture 守门模式直发 DELETE 验证);
 * 4. job_interests.uk_job_interests(student_id, job_id, type):同对二次收藏唯一键冲突;
 * 5. TransactionManager + MatchResultDao.insertBatch:RuntimeException 全量回滚
 *    (all-or-nothing),末尾补一次提交路径的批插与行数核对。
 * 红线:只动 skillmatch_test(守门 + t- 前缀),不连其他库,不 DROP/TRUNCATE。
 */
class DaoIntegrationTest {

    private static ConnectionManager manager;
    private static TransactionManager tx;
    private static StudentDao studentDao;
    private static JobInterestDao jobInterestDao;
    private static MatchResultDao matchResultDao;
    private static RecommendationRunDao recommendationRunDao;

    private static long insUser;
    private static long dupUserA;
    private static long dupUserB;
    private static long fkStudent;
    private static long favStudent;
    private static long runStudent;

    /** 学号发生器:类内自增,配合 t- 前缀行 @AfterAll 全清,不与演示数据撞号。 */
    private static final AtomicLong NO_SEQ = new AtomicLong();

    @BeforeAll
    static void seedFixture() {
        DbFixture.wipeTestRows();
        manager = DbFixture.manager();
        tx = new TransactionManager(manager);
        studentDao = new StudentDao(manager);
        jobInterestDao = new JobInterestDao(manager);
        matchResultDao = new MatchResultDao(manager);
        recommendationRunDao = new RecommendationRunDao(manager);
        insUser = DbFixture.insertTestUser("t-daoins", Role.STUDENT, "仓储甲");
        dupUserA = DbFixture.insertTestUser("t-daodupa", Role.STUDENT, "重复甲");
        dupUserB = DbFixture.insertTestUser("t-daodupb", Role.STUDENT, "重复乙");
        long fkUser = DbFixture.insertTestUser("t-daofk", Role.STUDENT, "外键生");
        fkStudent = DbFixture.insertTestStudent(fkUser, uniqueStudentNo(), "外键生", true);
        long favUser = DbFixture.insertTestUser("t-daofav", Role.STUDENT, "收藏生");
        favStudent = DbFixture.insertTestStudent(favUser, uniqueStudentNo(), "收藏生", true);
        long runUser = DbFixture.insertTestUser("t-daorun", Role.STUDENT, "运行生");
        runStudent = DbFixture.insertTestStudent(runUser, uniqueStudentNo(), "运行生", true);
    }

    @AfterAll
    static void cleanUp() {
        DbFixture.wipeTestRows();
    }

    // ------------------------------------------------------------ 用例 1

    @Test
    @DisplayName("StudentDao.insert:返回自增主键,回读字段与入参一致(share 固定 0)")
    void insertStudentReturnsGeneratedId() {
        String studentNo = uniqueStudentNo();
        long id = tx.inTransaction(conn -> studentDao.insert(
                conn, insUser, studentNo, "仓储甲", null, "2026级",
                EducationLevel.BACHELOR, 2028, "dao 测试简介"));
        assertTrue(id > 0, "自增主键应为正数");
        Optional<Student> found = studentDao.findById(id);
        assertTrue(found.isPresent(), "回读应找到刚插入的学生行");
        Student s = found.get();
        assertEquals(studentNo, s.studentNo(), "回读 student_no 一致");
        assertEquals("仓储甲", s.name(), "回读 name 一致");
        assertEquals(insUser, s.userId(), "回读 user_id 一致");
        assertFalse(s.shareWithAdvisor(), "insert SQL 固定写 share_with_advisor=0");
    }

    // ------------------------------------------------------------ 用例 2

    @Test
    @DisplayName("students.uk_students_no:重复学号以 DataAccessException 上抛,首行不受影响")
    void duplicateStudentNoViolatesUniqueConstraint() {
        String studentNo = uniqueStudentNo();
        long first = tx.inTransaction(conn -> studentDao.insert(
                conn, dupUserA, studentNo, "重复甲", null, "2026级",
                EducationLevel.BACHELOR, 2028, null));
        assertTrue(first > 0, "第一个学生插入成功");
        DataAccessException ex = assertThrows(DataAccessException.class,
                () -> tx.inTransaction(conn -> studentDao.insert(
                        conn, dupUserB, studentNo, "重复乙", null, "2026级",
                        EducationLevel.BACHELOR, 2028, null)),
                "不同用户同 student_no 应触发唯一键冲突");
        assertTrue(ex.getCause() instanceof SQLException,
                "根因应为 SQLException(DAO 的 throws 经 TransactionManager 包装,未吞掉)");
        assertTrue(ex.getCause().getMessage().contains("uk_students_no"),
                "冲突键应为 uk_students_no: " + ex.getCause().getMessage());
        assertEquals(1, DbFixture.count("students", "WHERE student_no = '" + studentNo + "'"),
                "失败插入已回滚,同学号仅一行");
    }

    // ------------------------------------------------------------ 用例 3

    @Test
    @DisplayName("fk_ss_skill(RESTRICT):被 student_skills 引用的技能删除被外键阻止")
    void deletingReferencedSkillBlockedByForeignKey() {
        // 运行时挑一个字典技能:不被 job_skills / learning_resources /
        // learning_path_items / student_skills(演示学生)引用,
        // 保证本用例插入的引用行是唯一的外键拦截者。
        long skillId = DbFixture.queryLong(
                "SELECT id FROM skills WHERE id NOT IN (SELECT skill_id FROM job_skills)"
                        + " AND id NOT IN (SELECT skill_id FROM learning_resources)"
                        + " AND id NOT IN (SELECT skill_id FROM learning_path_items)"
                        + " AND id NOT IN (SELECT skill_id FROM student_skills)"
                        + " ORDER BY id LIMIT 1");
        assertTrue(skillId > 0, "种子技能中应存在未被任何表引用的技能");
        DbFixture.insertTestStudentSkill(fkStudent, skillId, 4);
        assertEquals(1, DbFixture.count("student_skills", "WHERE skill_id = " + skillId),
                "本用例的 student_skills 引用行已就位");
        // SkillDao 没有 delete 入口(主代码无任何 DELETE FROM skills),
        // 按 DbFixture 守门模式直发该 DELETE,验证 fk_ss_skill 的 RESTRICT 语义。
        DataAccessException ex = assertThrows(DataAccessException.class,
                () -> manager.withConn(conn -> {
                    DbFixture.guard(conn);
                    try (PreparedStatement ps = conn.prepareStatement(
                            "DELETE FROM skills WHERE id = ?")) {
                        ps.setLong(1, skillId);
                        ps.executeUpdate();
                    }
                }), "删除被引用技能应触发外键冲突");
        assertTrue(ex.getCause() instanceof SQLException, "根因应为 SQLException");
        assertTrue(ex.getCause().getMessage().contains("fk_ss_skill"),
                "拦截外键应为 fk_ss_skill: " + ex.getCause().getMessage());
        assertEquals(1, DbFixture.count("skills", "WHERE id = " + skillId),
                "技能行仍在(RESTRICT 拦截,未被删除)");
    }

    // ------------------------------------------------------------ 用例 4

    @Test
    @DisplayName("job_interests.uk_job_interests:同(学生,岗位)二次收藏唯一键冲突")
    void duplicateFavoriteViolatesUniqueConstraint() {
        long jobId = DbFixture.queryLong(
                "SELECT id FROM jobs WHERE status = 'PUBLISHED' ORDER BY id LIMIT 1");
        assertTrue(jobId > 0, "种子岗位应含 PUBLISHED");
        tx.inTransaction(conn -> {
            jobInterestDao.insertFavorite(conn, favStudent, jobId, "t-dao 首次收藏");
            return null;
        });
        assertEquals(1, DbFixture.count("job_interests",
                        "WHERE student_id = " + favStudent + " AND job_id = " + jobId),
                "第一次收藏成功");
        DataAccessException ex = assertThrows(DataAccessException.class,
                () -> tx.inTransaction(conn -> {
                    jobInterestDao.insertFavorite(conn, favStudent, jobId, "t-dao 二次收藏");
                    return null;
                }), "同(学生,岗位)重复收藏应触发唯一键冲突");
        assertTrue(ex.getCause() instanceof SQLException, "根因应为 SQLException");
        assertTrue(ex.getCause().getMessage().contains("uk_job_interests"),
                "冲突键应为 uk_job_interests: " + ex.getCause().getMessage());
        assertEquals(1, DbFixture.count("job_interests",
                        "WHERE student_id = " + favStudent + " AND job_id = " + jobId),
                "失败插入已回滚,收藏仍只有一行");
    }

    // ------------------------------------------------------------ 用例 5

    @Test
    @DisplayName("insertBatch 事务回滚 all-or-nothing;提交路径批插行数核对")
    void insertBatchAllOrNothingRollback() {
        long jobA = publishedJobId(0);
        long jobB = publishedJobId(1);
        long jobC = publishedJobId(2);
        assertTrue(jobA > 0 && jobB > 0 && jobC > 0 && jobA != jobB && jobB != jobC,
                "种子岗位应有 3 个互不相同的 PUBLISHED: " + jobA + "/" + jobB + "/" + jobC);
        // 先提交 run 行(独立事务):回滚用例不应影响它。
        long runId = tx.inTransaction(conn -> recommendationRunDao.insert(
                conn, new RecommendationRun(0L, runStudent, "dao-test-v1",
                        "dao-test-hash", 13, 5, null)));
        assertTrue(runId > 0, "run 行应插入成功并返回 runId");
        assertEquals(1, DbFixture.count("recommendation_runs", "WHERE id = " + runId),
                "run 行已提交");

        // 回滚路径:批插 3 行后抛 RuntimeException → 整个事务全量回滚。
        List<MatchResult> rows = matchRows(runId, List.of(jobA, jobB, jobC));
        IllegalStateException boom = assertThrows(IllegalStateException.class,
                () -> tx.inTransaction(conn -> {
                    matchResultDao.insertBatch(conn, rows);
                    throw new IllegalStateException("dao 回滚用例");
                }), "RuntimeException 应原样上抛并触发回滚");
        assertEquals("dao 回滚用例", boom.getMessage(), "RuntimeException 原样上抛,不被包装");
        assertEquals(0, DbFixture.count("match_results", "WHERE run_id = " + runId),
                "回滚后该 run 的匹配结果应为 0 行(all-or-nothing)");
        assertEquals(1, DbFixture.count("recommendation_runs", "WHERE id = " + runId),
                "已提交的 run 行不受本次回滚影响");

        // 提交路径:同 run 批插 3 行,计数与列表回读均应为 3。
        tx.inTransaction(conn -> {
            matchResultDao.insertBatch(conn, matchRows(runId, List.of(jobA, jobB, jobC)));
            return null;
        });
        assertEquals(3, DbFixture.count("match_results", "WHERE run_id = " + runId),
                "提交路径批插 3 行");
        assertEquals(3, matchResultDao.listByRun(runId).size(), "listByRun 回读 3 行");
    }

    // ------------------------------------------------------------ 助手

    /** 每次类运行生成递增学号(@BeforeAll 已全清 t- 行,不会与历史数据撞号)。 */
    private static String uniqueStudentNo() {
        return "202581" + String.format("%09d", NO_SEQ.incrementAndGet());
    }

    /** 第 offset 个 PUBLISHED 岗位 id(offset 0 起,按 id 升序)。 */
    private static long publishedJobId(int offset) {
        return DbFixture.queryLong("SELECT id FROM jobs WHERE status = 'PUBLISHED'"
                + " ORDER BY id LIMIT 1 OFFSET " + offset);
    }

    /** 按 run/学生/岗位构造一批匹配结果(分数满足表 CHECK 约束,JSON 列给合法 JSON)。 */
    private static List<MatchResult> matchRows(long runId, List<Long> jobIds) {
        List<MatchResult> rows = new ArrayList<>();
        for (long jobId : jobIds) {
            rows.add(new MatchResult(runId, runStudent, jobId,
                    BigDecimal.valueOf(88.5), BigDecimal.valueOf(80.0),
                    BigDecimal.valueOf(70.0), BigDecimal.valueOf(60.0),
                    BigDecimal.valueOf(50.0), BigDecimal.valueOf(40.0),
                    BigDecimal.valueOf(0.9), MatchLevel.GOOD,
                    "[]", "[]", "[]"));
        }
        return rows;
    }
}