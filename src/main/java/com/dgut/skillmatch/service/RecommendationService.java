package com.dgut.skillmatch.service;

import com.dgut.skillmatch.config.AppConfig;
import com.dgut.skillmatch.database.TransactionManager;
import com.dgut.skillmatch.exception.BusinessException;
import com.dgut.skillmatch.exception.ValidationException;
import com.dgut.skillmatch.model.AccessLevel;
import com.dgut.skillmatch.model.CareerPreference;
import com.dgut.skillmatch.model.Certificate;
import com.dgut.skillmatch.model.Experience;
import com.dgut.skillmatch.model.Job;
import com.dgut.skillmatch.model.JobMajor;
import com.dgut.skillmatch.model.JobSkill;
import com.dgut.skillmatch.model.JobStatus;
import com.dgut.skillmatch.model.MatchDetail;
import com.dgut.skillmatch.model.MatchResult;
import com.dgut.skillmatch.model.Major;
import com.dgut.skillmatch.model.Project;
import com.dgut.skillmatch.model.RecommendationRun;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.model.Student;
import com.dgut.skillmatch.model.StudentSkill;
import com.dgut.skillmatch.recommendation.JobRequirement;
import com.dgut.skillmatch.recommendation.MatchEngine;
import com.dgut.skillmatch.recommendation.ProfileHasher;
import com.dgut.skillmatch.recommendation.StudentProfile;
import com.dgut.skillmatch.repository.AuditLogDao;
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
import com.dgut.skillmatch.util.JsonUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 智能推荐服务(E.7/E.8):
 * 读取画像与全部已发布岗位(事务外)→ 内存计算匹配 → 事务内写
 * recommendation_runs + match_results(批量)→ 老师/管理员代生成时同事务审计。
 */
public class RecommendationService {
    private final AccessService access;
    private final TransactionManager tx;
    private final AppConfig config;
    private final StudentDao studentDao;
    private final MajorDao majorDao;
    private final StudentSkillDao studentSkillDao;
    private final ProjectDao projectDao;
    private final ExperienceDao experienceDao;
    private final CertificateDao certificateDao;
    private final CareerPreferenceDao careerPreferenceDao;
    private final JobDao jobDao;
    private final JobSkillDao jobSkillDao;
    private final JobMajorDao jobMajorDao;
    private final JobCategoryDao jobCategoryDao;
    private final RecommendationRunDao runDao;
    private final MatchResultDao matchResultDao;
    private final AuditLogDao auditLogDao;

    public RecommendationService(AccessService access, TransactionManager tx, AppConfig config,
                                  StudentDao studentDao, MajorDao majorDao,
                                  StudentSkillDao studentSkillDao, ProjectDao projectDao,
                                  ExperienceDao experienceDao, CertificateDao certificateDao,
                                  CareerPreferenceDao careerPreferenceDao, JobDao jobDao,
                                  JobSkillDao jobSkillDao, JobMajorDao jobMajorDao,
                                  JobCategoryDao jobCategoryDao, RecommendationRunDao runDao,
                                  MatchResultDao matchResultDao, AuditLogDao auditLogDao) {
        this.access = access;
        this.tx = tx;
        this.config = config;
        this.studentDao = studentDao;
        this.majorDao = majorDao;
        this.studentSkillDao = studentSkillDao;
        this.projectDao = projectDao;
        this.experienceDao = experienceDao;
        this.certificateDao = certificateDao;
        this.careerPreferenceDao = careerPreferenceDao;
        this.jobDao = jobDao;
        this.jobSkillDao = jobSkillDao;
        this.jobMajorDao = jobMajorDao;
        this.jobCategoryDao = jobCategoryDao;
        this.runDao = runDao;
        this.matchResultDao = matchResultDao;
        this.auditLogDao = auditLogDao;
    }

    /** 生成结果(运行元数据 + Top-N 结果)。 */
    public record GenerationResult(long runId, String algorithmVersion, String profileHash,
                                    int candidateCount, int topN, List<MatchDetail> results) {
    }

    /** 生成推荐:学生本人,或辅导员(已授权)/ 管理员代生成(审计)。 */
    public GenerationResult generate(Session session, long studentId) {
        access.requireRole(session, Role.STUDENT, Role.ADVISOR, Role.ADMIN);
        access.checkStudentAccess(session, studentId, AccessLevel.GENERATE);

        StudentProfile profile = loadProfile(studentId);
        requireNonEmptyProfile(profile);
        List<Job> candidates = publishedJobs();
        if (candidates.isEmpty()) {
            throw new BusinessException("BIZ-006", "暂无可推荐岗位");
        }
        Map<Long, String> categoryNames = jobCategoryDao.list().stream()
                .collect(Collectors.toMap(c -> c.id(), c -> c.name()));
        Map<Long, List<JobSkill>> skillsByJob = jobSkillDao.listByJobIds(
                        candidates.stream().map(Job::id).toList()).stream()
                .collect(Collectors.groupingBy(JobSkill::jobId));
        Map<Long, List<JobMajor>> majorsByJob = jobMajorDao.listByJobIds(
                        candidates.stream().map(Job::id).toList()).stream()
                .collect(Collectors.groupingBy(JobMajor::jobId));

        // 内存计算(无 I/O,可反复执行)
        List<MatchResult> all = new ArrayList<>();
        Map<Long, LocalDateTime> publishedAt = new LinkedHashMap<>();
        for (Job job : candidates) {
            JobRequirement requirement = new JobRequirement(job,
                    categoryNames.getOrDefault(job.categoryId(), ""),
                    skillsByJob.getOrDefault(job.id(), List.of()),
                    majorsByJob.getOrDefault(job.id(), List.of()));
            all.add(MatchEngine.compute(0, studentId, profile, requirement));
            publishedAt.put(job.id(),
                    job.publishedAt() == null ? LocalDateTime.MIN : job.publishedAt());
        }
        // 排序口径(A.7):总分 ↓,置信度 ↓,发布时间 ↓,岗位 id ↑
        all.sort((a, b) -> {
            int c = b.totalScore().compareTo(a.totalScore());
            if (c != 0) {
                return c;
            }
            c = b.confidence().compareTo(a.confidence());
            if (c != 0) {
                return c;
            }
            c = publishedAt.get(b.jobId()).compareTo(publishedAt.get(a.jobId()));
            if (c != 0) {
                return c;
            }
            return Long.compare(a.jobId(), b.jobId());
        });
        int topN = Math.min(config.topN(), all.size());
        List<MatchResult> top = all.subList(0, topN);
        String profileHash = ProfileHasher.hash(profile);

        long runId = tx.inTransaction(conn -> {
            long id = runDao.insert(conn, new RecommendationRun(0, studentId,
                    config.algorithmVersion(), profileHash, all.size(), topN, null));
            List<MatchResult> withRunId = top.stream()
                    .map(r -> new MatchResult(id, r.studentId(), r.jobId(), r.totalScore(),
                            r.skillScore(), r.preferenceScore(), r.backgroundScore(),
                            r.experienceScore(), r.potentialScore(), r.confidence(),
                            r.matchLevel(), r.strengthsJson(), r.gapsJson(),
                            r.explanationJson()))
                    .collect(Collectors.toList());
            matchResultDao.insertBatch(conn, withRunId);
            if (session.role() != Role.STUDENT) {
                Map<String, Object> detail = new LinkedHashMap<>();
                detail.put("operator", session.username());
                detail.put("operatorRole", session.role().name());
                detail.put("studentId", studentId);
                detail.put("action", "GENERATE_RECOMMENDATION");
                detail.put("candidateCount", all.size());
                detail.put("topN", topN);
                auditLogDao.insert(conn, session.userId(), "RECOMMENDATION_GENERATE",
                        "student", studentId, JsonUtils.toJson(detail));
            }
            return id;
        });
        return new GenerationResult(runId, config.algorithmVersion(), profileHash,
                all.size(), topN, matchResultDao.listByRun(runId));
    }

    /** 推荐历史(E.9):本人/辅导员(已授权)/管理员可见。 */
    public List<RecommendationRun> listRuns(Session session, long studentId) {
        access.checkStudentAccess(session, studentId, AccessLevel.READ);
        return runDao.listByStudent(studentId, 50);
    }

    /** 指定运行的完整结果(先校验数据权限)。 */
    public List<MatchDetail> getRunResults(Session session, long runId) {
        RecommendationRun run = runDao.findById(runId).orElse(null);
        if (run == null) {
            throw new ValidationException("推荐记录不存在");
        }
        access.checkStudentAccess(session, run.studentId(), AccessLevel.READ);
        return matchResultDao.listByRun(runId);
    }

    /** 最近一次运行的结果(学生首页 E.2 / AI 辅导场景用)。 */
    public GenerationResult latestRun(Session session, long studentId) {
        access.checkStudentAccess(session, studentId, AccessLevel.READ);
        List<RecommendationRun> runs = runDao.listByStudent(studentId, 1);
        if (runs.isEmpty()) {
            return null;
        }
        RecommendationRun latest = runs.get(0);
        return new GenerationResult(latest.id(), latest.algorithmVersion(),
                latest.profileHash(), latest.candidateCount(), latest.topN(),
                matchResultDao.listByRun(latest.id()));
    }

    /** 匹配详情页(E.8):某次运行内单岗位结果。 */
    public MatchDetail getMatchDetail(Session session, long runId, long jobId) {
        RecommendationRun run = runDao.findById(runId).orElse(null);
        if (run == null) {
            throw new ValidationException("推荐记录不存在");
        }
        access.checkStudentAccess(session, run.studentId(), AccessLevel.READ);
        return matchResultDao.findInRun(runId, jobId).orElse(null);
    }

    // ------------------------------------------------------------ 内部

    /**
     * v2.0(BIZ-007):画像完全为空(无技能、无项目、无实习、无求职偏好)时不生成推荐,
     * 引导学生先完善画像;只有技能或只有项目等任一维度非空均放行。
     */
    private static void requireNonEmptyProfile(StudentProfile profile) {
        if (profile.skills().isEmpty() && profile.projects().isEmpty()
                && profile.experiences().isEmpty() && profile.preference() == null) {
            throw new BusinessException("BIZ-007", "请先完善画像,再生成推荐");
        }
    }

    /** 画像快照(引擎输入;全部事务外读取)。 */
    private StudentProfile loadProfile(long studentId) {
        Student student = studentDao.findById(studentId).orElse(null);
        if (student == null) {
            throw new ValidationException("学生档案不存在");
        }
        Major major = student.majorId() == null
                ? null : majorDao.findById(student.majorId()).orElse(null);
        CareerPreference preference = careerPreferenceDao.findByStudent(studentId).orElse(null);
        List<StudentSkill> skills = studentSkillDao.listByStudent(studentId);
        List<Project> projects = projectDao.listByStudent(studentId);
        List<Experience> experiences = experienceDao.listByStudent(studentId);
        List<Certificate> certificates = certificateDao.listByStudent(studentId);
        return new StudentProfile(student, major, skills, projects, experiences,
                certificates, preference);
    }

    /** 候选岗位 = 全部 PUBLISHED(推荐只用已发布岗位,8.2)。 */
    private List<Job> publishedJobs() {
        List<Long> ids = jobDao.listAllForAdmin().stream()
                .filter(j -> j.status() == JobStatus.PUBLISHED)
                .map(j -> j.id())
                .toList();
        List<Job> published = new ArrayList<>();
        for (Long id : ids) {
            jobDao.findById(id).ifPresent(published::add);
        }
        return published;
    }
}