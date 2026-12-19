package com.dgut.skillmatch.service;

import com.dgut.skillmatch.model.AuditLog;
import com.dgut.skillmatch.model.JobStatus;
import com.dgut.skillmatch.model.LlmLog;
import com.dgut.skillmatch.model.MatchDetail;
import com.dgut.skillmatch.model.MatchLevel;
import com.dgut.skillmatch.model.RecommendationRun;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.model.Student;
import com.dgut.skillmatch.recommendation.MatchEngine;
import com.dgut.skillmatch.recommendation.StudentProfile;
import com.dgut.skillmatch.repository.AuditLogDao;
import com.dgut.skillmatch.repository.CareerPreferenceDao;
import com.dgut.skillmatch.repository.CertificateDao;
import com.dgut.skillmatch.repository.ExperienceDao;
import com.dgut.skillmatch.repository.JobDao;
import com.dgut.skillmatch.repository.LlmLogDao;
import com.dgut.skillmatch.repository.MajorDao;
import com.dgut.skillmatch.repository.MatchResultDao;
import com.dgut.skillmatch.repository.ProjectDao;
import com.dgut.skillmatch.repository.RecommendationRunDao;
import com.dgut.skillmatch.repository.SkillDao;
import com.dgut.skillmatch.repository.StudentDao;
import com.dgut.skillmatch.repository.StudentSkillDao;
import com.dgut.skillmatch.repository.UserDao;
import com.dgut.skillmatch.recommendation.RequirementAudit;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 数据看板服务(E.19):
 * - loadOverview:三种角色都可见的匿名统计 + 学生明细表
 *   (学生无明细;老师=已授权学生;管理员=全部);
 * - load:管理端控制台(用户构成、审计与 AI 调用流水),仅 ADMIN。
 * 汇总统计均为匿名口径,不含个人身份字段(2.3)。
 */
public class DashboardService {
    /** 最近若干条(审计/AI 调用日志)。 */
    private static final int RECENT_LIMIT = 20;
    /** 技能分布取 Top-N(图表可读性)。 */
    private static final int ADOPTION_LIMIT = 8;
    /** 缺口技能统计取最近一次运行的 Top-5 结果。 */
    private static final int GAP_TOP = 5;

    private final AccessService access;
    private final UserDao userDao;
    private final StudentDao studentDao;
    private final MajorDao majorDao;
    private final SkillDao skillDao;
    private final StudentSkillDao studentSkillDao;
    private final ProjectDao projectDao;
    private final ExperienceDao experienceDao;
    private final CertificateDao certificateDao;
    private final CareerPreferenceDao careerPreferenceDao;
    private final JobDao jobDao;
    private final RecommendationRunDao runDao;
    private final MatchResultDao matchResultDao;
    private final AuditLogDao auditLogDao;
    private final LlmLogDao llmLogDao;

    public DashboardService(AccessService access, UserDao userDao, StudentDao studentDao,
                            MajorDao majorDao, SkillDao skillDao,
                            StudentSkillDao studentSkillDao, ProjectDao projectDao,
                            ExperienceDao experienceDao, CertificateDao certificateDao,
                            CareerPreferenceDao careerPreferenceDao, JobDao jobDao,
                            RecommendationRunDao runDao, MatchResultDao matchResultDao,
                            AuditLogDao auditLogDao, LlmLogDao llmLogDao) {
        this.access = access;
        this.userDao = userDao;
        this.studentDao = studentDao;
        this.majorDao = majorDao;
        this.skillDao = skillDao;
        this.studentSkillDao = studentSkillDao;
        this.projectDao = projectDao;
        this.experienceDao = experienceDao;
        this.certificateDao = certificateDao;
        this.careerPreferenceDao = careerPreferenceDao;
        this.jobDao = jobDao;
        this.runDao = runDao;
        this.matchResultDao = matchResultDao;
        this.auditLogDao = auditLogDao;
        this.llmLogDao = llmLogDao;
    }

    /** 管理端控制台数据(用户构成 + 审计/AI 流水)。 */
    public record DashboardData(Map<Role, Integer> usersByRole, int studentCount,
                                int skillCount, Map<JobStatus, Integer> jobsByStatus,
                                int auditCount, List<AuditLog> recentAudits,
                                List<LlmLog> recentLlmLogs) {
    }

    public DashboardData load(Session session) {
        access.requireRole(session, Role.ADMIN);
        return new DashboardData(userDao.countByRole(), studentDao.countAll(),
                skillDao.countAll(), jobDao.countByStatus(), auditLogDao.countAll(),
                auditLogDao.listRecent(RECENT_LIMIT), llmLogDao.listRecent(RECENT_LIMIT));
    }

    // ------------------------------------------------------------ E.19 三角色视图

    /** 匿名汇总 + 学生明细(明细仅老师/管理员)。 */
    public record OverviewData(int studentCount, int publishedJobCount,
                                int recommendationRunCount, int skillCount,
                                String avgMatchScore,
                                List<StudentSkillDao.SkillAdoption> skillAdoption,
                                List<JobDao.CategoryDemand> jobDemand,
                                List<StudentRow> studentRows) {
    }

    /** Latest run, selection limited to its first five displayed jobs. Zero is meaningful
     * only for the verified subset; unavailable evidence never yields a displayed zero. */
    public enum EvidenceState { NO_RUN, EMPTY_RUN, RANKED }
    public record RequiredSkillEvidence(EvidenceState state, int sampled, int assessed, int unlisted,
                                        int below, int unrated) {
        private static RequiredSkillEvidence unavailable(EvidenceState state) {
            return new RequiredSkillEvidence(state, 0, 0, 0, 0, 0);
        }
    }

    /** 学生明细：画像完整度是当前值，必需技能核对只看生成推荐时的记录。 */
    public record StudentRow(long studentId, String studentNo, String name, String majorName,
                             int completenessPercent, String avgScore, RequiredSkillEvidence evidence) {
    }

    public OverviewData loadOverview(Session session) {
        access.requireLogin(session);
        int studentCount = studentDao.countAll();
        int skillCount = skillDao.countAll();
        int publishedJobCount = jobDao.countByStatus().getOrDefault(JobStatus.PUBLISHED, 0);
        int runCount = runDao.countAll();
        BigDecimal avgAll = matchResultDao.avgAllTotalScore();
        String avgMatchScore = avgAll == null
                ? "暂无" : MatchLevel.formatScore(avgAll.doubleValue());
        List<StudentRow> rows = null;
        if (session.role() != Role.STUDENT) {
            List<StudentDao.StudentListItem> students = session.role() == Role.ADMIN
                    ? studentDao.listAll() : studentDao.listSharedWithAdvisor();
            rows = new ArrayList<>();
            for (StudentDao.StudentListItem item : students) {
                var current = studentDao.findById(item.id()).orElse(null);
                if (current == null || (session.role() == Role.ADVISOR && !current.shareWithAdvisor())) {
                    continue; // Roster and profile are separate reads; a stale row is not a grant.
                }
                rows.add(studentRow(item, current));
            }
        }
        return new OverviewData(studentCount, publishedJobCount, runCount, skillCount,
                avgMatchScore, studentSkillDao.adoptionCounts(ADOPTION_LIMIT),
                jobDao.countPublishedByCategory(), rows);
    }

    private StudentRow studentRow(StudentDao.StudentListItem item, Student student) {
        StudentProfile profile = new StudentProfile(student,
                student.majorId() == null
                        ? null : majorDao.findById(student.majorId()).orElse(null),
                studentSkillDao.listByStudent(item.id()),
                projectDao.listByStudent(item.id()),
                experienceDao.listByStudent(item.id()),
                certificateDao.listByStudent(item.id()),
                careerPreferenceDao.findByStudent(item.id()).orElse(null));
        int completeness = (int) Math.round(MatchEngine.profileCompleteness(profile) * 100);
        String avgScore = "暂无";
        var evidence = RequiredSkillEvidence.unavailable(EvidenceState.NO_RUN);
        List<RecommendationRun> runs = runDao.listByStudent(item.id(), 1);
        if (!runs.isEmpty()) {
            BigDecimal avg = matchResultDao.avgTotalScoreInLatestRun(item.id());
            if (avg != null) {
                avgScore = MatchLevel.formatScore(avg.doubleValue());
            }
            evidence = requiredSkillEvidence(matchResultDao.listByRun(runs.getFirst().id()));
        }
        return new StudentRow(item.id(), item.studentNo(), item.name(),
                item.majorName() == null ? "未填" : item.majorName(),
                completeness, avgScore, evidence);
    }

    /** Only verified, job-bound required-skill snapshots; legacy gaps are a truncated
     * mix of required and preferred skills and cannot recover missing self-ratings. */
    static RequiredSkillEvidence requiredSkillEvidence(List<MatchDetail> results) {
        if (results.isEmpty()) return RequiredSkillEvidence.unavailable(EvidenceState.EMPTY_RUN);
        Set<Long> below = new LinkedHashSet<>();
        Set<Long> unrated = new LinkedHashSet<>();
        int limit = Math.min(GAP_TOP, results.size());
        int assessed = 0, unlisted = 0;
        for (var detail : results.subList(0, limit)) {
            var audit = RequirementAudit.read(detail).orElse(null);
            if (audit == null || audit.required().stream().anyMatch(s -> s.id() <= 0)) continue;
            if (audit.required().isEmpty()) {
                unlisted++;
                continue;
            }
            assessed++;
            for (var skill : audit.required()) {
                if (skill.level() == null) unrated.add(skill.id());
                else if (!skill.met()) below.add(skill.id());
            }
        }
        return new RequiredSkillEvidence(EvidenceState.RANKED, limit, assessed, unlisted, below.size(), unrated.size());
    }
}
