package com.dgut.skillmatch.qa;

import com.dgut.skillmatch.DbFixture;
import com.dgut.skillmatch.exception.AuthenticationException;
import com.dgut.skillmatch.exception.AuthorizationException;
import com.dgut.skillmatch.exception.ValidationException;
import com.dgut.skillmatch.model.EmploymentType;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.model.UserStatus;
import com.dgut.skillmatch.recommendation.EvidenceRanker;
import com.dgut.skillmatch.repository.EvidencePreviewDao;
import com.dgut.skillmatch.repository.StudentDao;
import com.dgut.skillmatch.repository.UserDao;
import com.dgut.skillmatch.service.AccessService;
import com.dgut.skillmatch.service.JobComparisonService;
import com.dgut.skillmatch.service.JobComparisonService.ComparedJob;
import com.dgut.skillmatch.service.JobComparisonService.TrainingTarget;
import com.dgut.skillmatch.service.Session;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** M1 黑盒验收：预先手算的矩阵，真实 MySQL；不复用生产评分函数或演示学生水平。 */
class JobComparisonAcceptanceTest {
    private final List<Long> jobs = new ArrayList<>();
    private JobComparisonService service;
    private Session owner;
    private long student;
    private long a, b, c;

    @BeforeEach
    void prepare() {
        DbFixture.wipeTestRows();
        var db = DbFixture.manager();
        service = new JobComparisonService(new AccessService(new UserDao(db), new StudentDao(db)), db);
        owner = account("t-qa-m1", Role.STUDENT);
        student = DbFixture.insertTestStudent(owner.userId(), "99013012001", "甲", true);
        a = publish("岗位甲");
        b = publish("岗位乙");
        c = publish("岗位丙");
    }

    @AfterEach
    void cleanup() {
        DbFixture.wipeTestRows();
        DbFixture.manager().withConn(conn -> {
            DbFixture.guard(conn);
            try (var ps = conn.prepareStatement("DELETE FROM jobs WHERE id=? AND source='t-qa-m1'")) {
                for (long id : jobs) {
                    ps.setLong(1, id);
                    ps.addBatch();
                }
                ps.executeBatch();
            }
        });
    }

    private Session account(String name, Role role) {
        return new Session(DbFixture.insertTestUser(name, role, name), name, role, name);
    }

    private long publish(String title) {
        long id = DbFixture.manager().withConn(conn -> {
            DbFixture.guard(conn);
            try (var ps = conn.prepareStatement("""
                    INSERT INTO jobs (title, category_id, company_name, city, education_requirement,
                                      description, status, source, published_at, employment_type)
                    VALUES (?, 1, '虚构单位', '广州', 'ANY', '文字提及 Python、Java，不等于必需条件',
                            'PUBLISHED', 't-qa-m1', NOW(), ?)
                    """, Statement.RETURN_GENERATED_KEYS)) {
                ps.setString(1, title);
                ps.setString(2, jobs.isEmpty() ? "INTERNSHIP" : "FULL_TIME");
                ps.executeUpdate();
                try (var keys = ps.getGeneratedKeys()) {
                    assertTrue(keys.next());
                    return keys.getLong(1);
                }
            }
        });
        jobs.add(id);
        return id;
    }

    @Test
    void singleListingAndMixedPairStayAvailableWithoutProfileAndReflectNewRatings() {
        skill(1, 0, 4, 3, 1);
        var newStudent = account("t-qa-m1-new", Role.STUDENT);
        var before = rowCounts();
        var internship = service.published(newStudent, a);
        var fullTime = service.published(newStudent, b);
        assertEquals(EmploymentType.INTERNSHIP, internship.employment());
        assertEquals(EmploymentType.FULL_TIME, fullTime.employment());
        assertEquals(internship.company(), fullTime.company());
        var pair = List.of(b, a);
        var empty = service.compare(newStudent, pair);
        assertFalse(empty.profile().present());
        assertEquals(List.of(fullTime, internship), empty.jobs().stream().map(ComparedJob::listing).toList());
        assertTrue(empty.jobs().stream().allMatch(job -> job.unknownCount() == 1));
        assertTrue(empty.targets().isEmpty());
        assertEquals(before, rowCounts());

        var profile = DbFixture.insertTestStudent(newStudent.userId(), "99013012003", "丙", false);
        DbFixture.insertTestStudentSkill(profile, 1, 3);
        var refreshed = service.compare(newStudent, pair);
        assertTrue(refreshed.profile().present());
        assertEquals(1, refreshed.jobs().getFirst().metCount());
        assertEquals(1, refreshed.jobs().getLast().belowCount());
        assertTrue(refreshed.targets().isEmpty());
        assertTrue(service.compare(owner, pair).jobs().stream().allMatch(job -> job.unknownCount() == 1));
    }

    /** 正数=必需，负数=优先，0=该岗位没有此要求；current=0 表示未填。 */
    private void skill(int skillId, int current, int x, int y, int z) {
        if (current > 0) DbFixture.insertTestStudentSkill(student, skillId, current);
        DbFixture.manager().withConn(conn -> {
            DbFixture.guard(conn);
            try (var ps = conn.prepareStatement("""
                    INSERT INTO job_skills (job_id, skill_id, importance, min_level) VALUES (?,?,?,?)
                    """)) {
                int[] levels = {x, y, z};
                for (int i = 0; i < levels.length; i++) {
                    if (levels[i] == 0) continue;
                    ps.setLong(1, jobs.get(i));
                    ps.setInt(2, skillId);
                    ps.setString(3, levels[i] > 0 ? "REQUIRED" : "PREFERRED");
                    ps.setInt(4, Math.abs(levels[i]));
                    ps.addBatch();
                }
                ps.executeBatch();
            }
        });
    }

    @Test
    void twoDistinctProfilesAndThreePublishedJobsUseOnlySelfReportedLevels() {
        skill(1, 2, 3, 3, 5);
        skill(2, 0, 4, 4, 4);
        skill(3, 3, 3, 2, 1);
        skill(4, 1, -4, -4, -4);
        skill(5, 2, 3, 0, 2);
        var ids = List.of(c, a, b);
        var before = rowCounts();
        var result = service.compare(owner, ids);
        assertEquals(ids, result.jobs().stream().map(ComparedJob::jobId).toList());
        var first = result.jobs().getFirst();
        assertEquals(4, first.requiredCount());
        assertEquals(2, first.metCount());
        assertEquals(1, first.belowCount());
        assertEquals(1, first.unknownCount());
        var missing = first.skills().stream().filter(s -> s.skillId() == 2).findFirst().orElseThrow();
        assertNull(missing.currentLevel());
        assertEquals("UNKNOWN", missing.status().name());
        // Java:2→3 新增两个岗位，2→5 只有三个；未知、优先、已达和单岗缺口均不入选。
        assertEquals(1, result.targets().size());
        var t = result.targets().getFirst();
        assertEquals(1L, t.skillId());
        assertEquals(2, t.currentLevel());
        assertEquals(3, t.targetLevel());
        assertEquals(Set.of(a, b), Set.copyOf(t.jobIds()));
        assertEquals(before, rowCounts());

        var other = account("t-qa-m1-2", Role.STUDENT);
        DbFixture.insertTestStudent(other.userId(), "99013012002", "乙", false);
        var blank = service.compare(other, ids);
        assertTrue(blank.targets().isEmpty());
        assertTrue(blank.jobs().stream().allMatch(job -> job.requiredCount() == job.unknownCount()));
        assertEquals(result, service.compare(owner, ids));
    }

    @Test
    void liveMajorCheckCountsEachOpeningOnceAndPreservesUnknownAndUnfilteredTargets() {
        skill(1, 2, 3, 3, 3);
        skill(2, 0, 4, 4, 4);
        DbFixture.manager().withConn(conn -> {
            DbFixture.guard(conn);
            try (var ps = conn.prepareStatement("""
                    INSERT INTO job_majors(job_id, major_id, requirement_type)
                    VALUES (?, 1, 'REQUIRED'), (?, 1, 'PREFERRED'), (?, 1, 'REQUIRED'), (?, 2, 'REQUIRED')
                    """)) {
                ps.setLong(1, a);
                ps.setLong(2, b);
                ps.setLong(3, c);
                ps.setLong(4, c);
                assertEquals(4, ps.executeUpdate());
            }
        });
        var missing = service.compare(owner, jobs).preparation();
        assertEquals(List.of(a, c), missing.notices().stream().map(n -> n.jobId()).toList());
        assertTrue(missing.exercises().isEmpty());
        DbFixture.manager().withConn(conn -> {
            DbFixture.guard(conn);
            try (var ps = conn.prepareStatement("UPDATE students SET major_id=2 WHERE id=?")) {
                ps.setLong(1, student);
                assertEquals(1, ps.executeUpdate());
            }
        });
        var before = rowCounts();
        var result = service.compare(owner, List.of(c, a, b));
        assertTrue(result.jobs().stream().allMatch(j -> j.requiredCount() == 2));
        assertEquals(List.of(c, a, b), result.targets().getFirst().jobIds());
        var plan = result.preparation();
        assertEquals(3, plan.selected());
        assertEquals(1, plan.notices().size());
        assertEquals(a, plan.notices().getFirst().jobId());
        assertTrue(plan.notices().getFirst().conflicts().isEmpty());
        assertEquals(List.of(c, b), plan.exercises().getFirst().target().jobIds());
        assertTrue(plan.exercises().getFirst().impacts().stream()
                .allMatch(row -> row.unassessed() == 1 && row.remainingGaps() == 0));
        assertEquals(before, rowCounts());
    }

    @Test
    void equalEfficiencyUsesCoverageThenSkillIdAndNeverRepeatsOneSkill() {
        skill(1, 1, 3, 3, 4);  // 2/2 = 3/3，选择 4 级，覆盖三岗。
        skill(2, 1, 3, 3, 0);  // 2/2，按覆盖数排在技能 1 后。
        skill(3, 1, 3, 3, 0);  // 同分同覆盖，ID 升序，截断第四项。
        skill(4, 1, 2, 2, 0);  // 2/1，第一。
        var result = service.compare(owner, jobs);
        assertEquals(List.of(4L, 1L, 2L), result.targets().stream().map(TrainingTarget::skillId).toList());
        var t = result.targets().get(1);
        assertEquals(4, t.targetLevel());
        assertEquals(Set.of(a, b, c), Set.copyOf(t.jobIds()));
        assertEquals(result, service.compare(owner, jobs));
        assertEquals(List.of(4L, 1L, 2L), service.compare(owner, List.of(b, c, a))
                .targets().stream().map(TrainingTarget::skillId).toList());
    }

    @Test
    void noCommonDeficitWhenOneJobHasOnlyPreferredSkillsOrNoRequirements() {
        skill(1, 1, 4, -4, 0);
        var result = service.compare(owner, List.of(b, c));
        assertEquals(2, result.jobs().size());
        assertTrue(result.jobs().stream().allMatch(j -> j.requiredCount() == 0 && j.metCount() == 0));
        assertTrue(result.targets().isEmpty());
        assertTrue(service.compare(owner, List.of(a, b)).targets().isEmpty());
    }

    @Test
    void rejectsWrongSizeOrRepeatedIdsAndDoesNotReuseStaleResults() {
        long fourth = publish("岗位丁");
        assertThrows(ValidationException.class, () -> service.compare(owner, null));
        assertThrows(ValidationException.class, () -> service.compare(owner, Arrays.asList(a, null)));
        assertThrows(ValidationException.class, () -> service.published(owner, -1));
        assertThrows(JobComparisonService.UnavailableJobsException.class,
                () -> service.published(owner, Long.MAX_VALUE));
        for (var invalid : List.of(List.<Long>of(), List.of(a), List.of(a, a), List.of(a, b, a),
                List.of(a, b, c, fourth), List.of(0L, a))) {
            assertThrows(ValidationException.class, () -> service.compare(owner, invalid));
        }
        assertEquals(a, service.published(owner, a).id());
        assertEquals(3, service.compare(owner, List.of(a, b, c)).jobs().size());
        DbFixture.manager().withConn(conn -> {
            DbFixture.guard(conn);
            try (var ps = conn.prepareStatement("UPDATE jobs SET status=? WHERE id=? AND source='t-qa-m1'")) {
                ps.setString(1, "ARCHIVED");
                ps.setLong(2, a);
                assertEquals(1, ps.executeUpdate());
                ps.setString(1, "DRAFT");
                ps.setLong(2, c);
                assertEquals(1, ps.executeUpdate());
            }
        });
        var stale = assertThrows(JobComparisonService.UnavailableJobsException.class,
                () -> service.compare(owner, List.of(a, b, c)));
        assertEquals(Set.of(a, c), Set.copyOf(stale.jobIds()));
        for (long id : List.of(a, c)) {
            assertEquals(List.of(id), assertThrows(JobComparisonService.UnavailableJobsException.class,
                    () -> service.published(owner, id)).jobIds());
        }
        assertEquals(2, service.compare(owner, List.of(b, fourth)).jobs().size());
    }

    @Test
    void experimentAndComparisonAgreeOnEveryRequirementEvenBeforeProfileCreation() {
        skill(1, 3, 3, 4, 4);
        skill(2, 0, 4, 0, 4);
        skill(3, 2, -2, -3, 3);
        var noProfile = account("t-qa-m1-cold", Role.STUDENT);
        var before = rowCounts();
        var dao = new EvidencePreviewDao(DbFixture.manager());
        for (Session user : List.of(owner, noProfile)) {
            var comparison = service.compare(user, jobs);
            var snapshot = dao.forStudentUser(user.userId());
            var ranked = EvidenceRanker.rank(snapshot.levels(), snapshot.jobs());
            assertEquals(DbFixture.count("jobs", "WHERE status='PUBLISHED'"), ranked.size());
            if (!comparison.profile().present()) {
                assertTrue(ranked.stream().allMatch(row -> row.range().isEmpty()));
            }
            for (var job : comparison.jobs()) {
                var row = ranked.stream().filter(r -> r.opening().jobId() == job.jobId()).findFirst().orElseThrow();
                assertEquals(job.requiredCount(), row.required());
                assertEquals(job.metCount(), row.met());
                assertEquals(job.unknownCount(), row.unknown());
                assertEquals(job.skills().size(), row.checks().size());
                for (var skill : job.skills()) {
                    var check = row.checks().stream()
                            .filter(s -> s.requirement().skillId() == skill.skillId()).findFirst().orElseThrow();
                    assertEquals(skill.currentLevel(), check.level());
                    assertEquals(skill.requiredLevel(), check.requirement().minLevel());
                    assertEquals(skill.importance(), check.requirement().importance());
                    assertEquals(skill.status().name(), check.state().name());
                }
            }
        }
        assertEquals(before, rowCounts());
    }

    @Test
    void studentOnlyEvenWithAdvisorSharingEnabled() {
        assertThrows(AuthenticationException.class, () -> service.compare(null, jobs));
        assertThrows(AuthenticationException.class, () -> service.published(null, a));
        for (Role role : List.of(Role.ADMIN, Role.ADVISOR)) {
            var staff = account("t-qa-m1-" + role.name(), role);
            assertThrows(AuthorizationException.class, () -> service.compare(staff, jobs));
            assertThrows(AuthorizationException.class, () -> service.published(staff, a));
        }
        DbFixture.setUserStatusRaw(owner.userId(), UserStatus.DISABLED);
        assertThrows(AuthenticationException.class, () -> service.compare(owner, jobs));
        assertThrows(AuthenticationException.class, () -> service.published(owner, a));
    }

    private List<Integer> rowCounts() {
        return List.of("application_events", "recommendation_runs", "match_results", "job_interests",
                "student_skills", "learning_paths", "resume_analyses", "llm_logs", "audit_logs")
                .stream().map(table -> DbFixture.count(table, null)).toList();
    }
}
