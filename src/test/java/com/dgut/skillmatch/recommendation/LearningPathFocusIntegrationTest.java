package com.dgut.skillmatch.recommendation;

import com.dgut.skillmatch.DbFixture;
import com.dgut.skillmatch.database.TransactionManager;
import com.dgut.skillmatch.exception.ValidationException;
import com.dgut.skillmatch.model.*;
import com.dgut.skillmatch.repository.*;
import com.dgut.skillmatch.service.AccessService;
import com.dgut.skillmatch.service.LearningPathService;
import com.dgut.skillmatch.service.Session;
import com.dgut.skillmatch.util.JsonUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static com.dgut.skillmatch.model.RequirementType.*;
import static org.junit.jupiter.api.Assertions.*;

/** 同一 v3/Q1 快照：评分差距摘要不等于应该优先练的必需项。仅写隔离测试库。 */
class LearningPathFocusIntegrationTest {
    private long studentId;
    private Session session;
    private LearningPathService paths;
    private static final long JOB = 1;

    @BeforeEach void setup() {
        DbFixture.wipeTestRows();
        long user = DbFixture.insertTestUser("t-pathfocus", Role.STUDENT, "核对");
        studentId = DbFixture.insertTestStudent(user, "20247508", "核对", false);
        session = new Session(user, "t-pathfocus", Role.STUDENT, "核对");
        var db = DbFixture.manager();
        paths = new LearningPathService(new AccessService(new UserDao(db), new StudentDao(db)),
                new TransactionManager(db), new LearningPathDao(db), new LearningResourceDao(db),
                new SkillDao(db), new StudentSkillDao(db), new RecommendationRunDao(db), new MatchResultDao(db));
    }

    @AfterEach void cleanup() {
        DbFixture.wipeTestRows();
    }

    private static JobSkill skill(String name, RequirementType type, int weight) {
        long id = DbFixture.queryLong("SELECT id FROM skills WHERE name='" + name + "'");
        return new JobSkill(JOB, id, name, type, 5, BigDecimal.valueOf(weight));
    }

    private long save(List<JobSkill> requirements, List<StudentSkill> ratings) {
        var student = new Student(studentId, session.userId(), "20247508", "核对", null, null,
                EducationLevel.BACHELOR, 2027, null, false);
        var profile = new StudentProfile(student, null, ratings, List.of(), List.of(), List.of(), null);
        var job = new Job(JOB, "模拟", 1, "示例", "深圳", null, null, EducationRequirement.ANY,
                null, null, "", "", EmploymentType.BOTH, WorkMode.REMOTE, JobStatus.PUBLISHED, "SEED", null);
        var req = new JobRequirement(job, "测试", requirements, List.of());
        var audit = RequirementAudit.capture(profile, req);
        var detail = JsonUtils.toJson(Map.of("enhance", Map.of("effectiveVersion", "3.0", "requirements", audit)));
        String gaps = JsonUtils.toJson(MatchEngine.gapItems(profile, req, true));
        var db = DbFixture.manager();
        return new TransactionManager(db).inTransaction(conn -> {
            DbFixture.guard(conn);
            long run = new RecommendationRunDao(db).insert(conn,
                    new RecommendationRun(0, studentId, "3.0", "0".repeat(64), 1, 1, null));
            var z = BigDecimal.ZERO;
            new MatchResultDao(db).insertBatch(conn, List.of(new MatchResult(run, studentId, JOB,
                    z, z, z, z, z, z, z, MatchLevel.LOW, "[]", gaps, detail, 1)));
            return run;
        });
    }

    @Test void preferredSkillsCannotCrowdOutTheOnlyRequiredExerciseOnEitherEntry() {
        var redis = skill("Redis", REQUIRED, 3);
        long id = save(List.of(redis, skill("Java", PREFERRED, 2), skill("Python", PREFERRED, 2),
                skill("Docker", PREFERRED, 2)), List.of(new StudentSkill(studentId, redis.skillId(), 4, null)));
        var stored = new MatchResultDao(DbFixture.manager()).findInRun(id, JOB).orElseThrow();
        assertFalse(stored.gapsJson().contains("Redis"));
        var first = ActionGuidance.plan(RequirementAudit.read(stored).orElseThrow()).focus();
        assertEquals("Redis", first.name());
        var detail = paths.generateFromLatest(session, studentId, JOB, id);
        assertEquals(List.of("Redis"), detail.items().stream().map(LearningPathItem::skillName).toList());
        paths.archivePath(session, detail.path().id());
        var standalone = paths.generateFromLatest(session, studentId, JOB);
        assertEquals(List.of("Redis"), standalone.items().stream().map(LearningPathItem::skillName).toList());
    }

    @Test void weightThenIdWinsRegardlessOfRelativeGapAndInputOrder() {
        var redis = skill("Redis", REQUIRED, 3);
        var python = skill("Python", REQUIRED, 2);
        var java = skill("Java", REQUIRED, 2);
        var gaps = List.of(python, java, redis);
        long id = save(gaps, gaps.stream().map(s -> new StudentSkill(studentId, s.skillId(),
                s == redis ? 4 : 1, null)).toList());
        var detail = paths.generateFromLatest(session, studentId, JOB, id);
        assertEquals(List.of("Redis", "Java", "Python"), detail.items().stream()
                .map(LearningPathItem::skillName).toList());
    }

    @Test void staleSkillIdentityCannotBeSilentlyReplacedByAnotherGap() {
        var redis = skill("Redis", REQUIRED, 3);
        var old = new JobSkill(JOB, redis.skillId(), "旧版 Redis", REQUIRED, 5, redis.weight());
        var java = skill("Java", REQUIRED, 2);
        long id = save(List.of(old, java), List.of(new StudentSkill(studentId, redis.skillId(), 4, null),
                new StudentSkill(studentId, java.skillId(), 1, null)));
        assertThrows(ValidationException.class, () -> paths.generateFromLatest(session, studentId, JOB, id));
        assertNull(paths.activePath(session, studentId));
    }

    @Test void missingRequiredRatingStillBlocksTheDetailAction() {
        var redis = skill("Redis", REQUIRED, 3);
        long id = save(List.of(redis, skill("Java", REQUIRED, 2)),
                List.of(new StudentSkill(studentId, redis.skillId(), 4, null)));
        assertThrows(ValidationException.class, () -> paths.generateFromLatest(session, studentId, JOB, id));
        assertNull(paths.activePath(session, studentId));
    }
}
