package com.dgut.skillmatch.service;

import com.dgut.skillmatch.database.TransactionManager;
import com.dgut.skillmatch.exception.BusinessException;
import com.dgut.skillmatch.exception.ValidationException;
import com.dgut.skillmatch.model.Job;
import com.dgut.skillmatch.intake.SourceIndexMain;
import com.dgut.skillmatch.model.JobMajor;
import com.dgut.skillmatch.model.JobSkill;
import com.dgut.skillmatch.model.JobStatus;
import com.dgut.skillmatch.model.JobSummary;
import com.dgut.skillmatch.model.RequirementType;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.repository.AuditLogDao;
import com.dgut.skillmatch.repository.JobCategoryDao;
import com.dgut.skillmatch.repository.JobDao;
import com.dgut.skillmatch.repository.JobMajorDao;
import com.dgut.skillmatch.repository.JobSkillDao;
import com.dgut.skillmatch.repository.SkillDao;
import com.dgut.skillmatch.util.JdbcTimes;
import com.dgut.skillmatch.util.JsonUtils;
import com.dgut.skillmatch.util.ValidationUtils;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 岗位服务:学生/辅导员/管理员共用列表与详情;
 * 管理员岗位维护走状态机(8.2:发布/归档/删除均审计)。
 */
public class JobService {
    private final AccessService access;
    private final TransactionManager tx;
    private final JobDao jobDao;
    private final JobSkillDao jobSkillDao;
    private final JobMajorDao jobMajorDao;
    private final JobCategoryDao jobCategoryDao;
    private final SkillDao skillDao;
    private final AuditLogDao auditLogDao;

    public JobService(AccessService access, TransactionManager tx, JobDao jobDao,
                      JobSkillDao jobSkillDao, JobMajorDao jobMajorDao,
                      JobCategoryDao jobCategoryDao, SkillDao skillDao,
                      AuditLogDao auditLogDao) {
        this.access = access;
        this.tx = tx;
        this.jobDao = jobDao;
        this.jobSkillDao = jobSkillDao;
        this.jobMajorDao = jobMajorDao;
        this.jobCategoryDao = jobCategoryDao;
        this.skillDao = skillDao;
        this.auditLogDao = auditLogDao;
    }

    /** 分页结果(岗位列表页)。 */
    public record JobPage(List<JobSummary> jobs, int total, int page, int pageSize) {
        public int totalPages() {
            return Math.max(1, (total + pageSize - 1) / pageSize);
        }
    }

    public JobPage searchPublishedJobs(Session session, JobDao.JobSearch search) {
        access.requireLogin(session);
        List<JobSummary> jobs = jobDao.searchPublished(search);
        int total = jobDao.countPublished(search);
        return new JobPage(jobs, total, search.page(), search.pageSize());
    }

    /** 岗位详情(全角色可见;学生另查收藏/意向状态由 JobInterestService 提供)。 */
    public JobDetail getJobDetail(Session session, long jobId) {
        access.requireLogin(session);
        Job job = jobDao.findById(jobId).orElse(null);
        if (job == null) {
            throw new ValidationException("岗位不存在");
        }
        if (job.status() != JobStatus.PUBLISHED && session.role() != Role.ADMIN) {
            // 未发布岗位只对管理员可见
            throw new ValidationException("岗位不存在");
        }
        String categoryName = jobCategoryDao.findById(job.categoryId())
                .map(c -> c.name()).orElse("");
        return new JobDetail(job, categoryName,
                jobSkillDao.listByJob(jobId), jobMajorDao.listByJob(jobId));
    }

    /** 详情视图数据。 */
    public record JobDetail(Job job, String categoryName,
                            List<JobSkill> skills, List<JobMajor> majors) {
    }

    /** 管理端:全部岗位(含 DRAFT/ARCHIVED)。 */
    public List<JobSummary> listAllForAdmin(Session session) {
        access.requireRole(session, Role.ADMIN);
        return jobDao.listAllForAdmin();
    }

    /** Public-source cross-checks only; these references are not jobs and have no publish action. */
    public List<SourceIndexMain.Link> sourceReferences(Session session) throws java.io.IOException {
        access.requireRole(session, Role.ADMIN);
        return SourceIndexMain.archivedReferences();
    }

    /** Student references use only the public archive, never private index rows or admin metrics. */
    public List<SourceIndexMain.Link> studentPublicReferences(Session session) throws java.io.IOException {
        access.requireRole(session, Role.STUDENT);
        return SourceIndexMain.archivedReferences();
    }

    // ------------------------------------------------------------ 管理员维护

    /** 新建岗位(保存为 DRAFT)。 */
    public long createJob(Session session, Job job, List<JobSkill> skills, List<JobMajor> majors) {
        access.requireRole(session, Role.ADMIN);
        validateJob(job, skills);
        if (isIntakeSource(job)) {
            throw new ValidationException("此来源标记仅限审核入库流程使用");
        }
        Job draft = withStatus(job, JobStatus.DRAFT);
        return tx.inTransaction(conn -> {
            long jobId = jobDao.insert(conn, draft);
            jobSkillDao.replaceAll(conn, jobId, skills);
            jobMajorDao.replaceAll(conn, jobId, majors);
            return jobId;
        });
    }

    /** 编辑岗位(仅 DRAFT 可编辑)。 */
    public void updateJob(Session session, long jobId, Job job,
                          List<JobSkill> skills, List<JobMajor> majors) {
        access.requireRole(session, Role.ADMIN);
        Job existing = jobDao.findById(jobId).orElse(null);
        if (existing == null) {
            throw new ValidationException("岗位不存在");
        }
        requireEditableOrigin(existing);
        if (existing.status() != JobStatus.DRAFT) {
            throw new BusinessException("BIZ-003", "当前岗位状态不允许此操作");
        }
        validateJob(job, skills);
        Job updated = withStatus(job, JobStatus.DRAFT);
        tx.inTransaction(conn -> {
            jobDao.update(conn, new Job(jobId, updated.title(), updated.categoryId(),
                    updated.companyName(), updated.city(), updated.salaryMin(),
                    updated.salaryMax(), updated.educationRequirement(),
                    updated.graduationYearMin(), updated.graduationYearMax(),
                    updated.description(), updated.responsibilities(),
                    updated.employmentType(), updated.workMode(), JobStatus.DRAFT,
                    existing.source(), existing.publishedAt()));
            jobSkillDao.replaceAll(conn, jobId, skills);
            jobMajorDao.replaceAll(conn, jobId, majors);
            return null;
        });
    }

    /** 发布:DRAFT → PUBLISHED,审计 JOB_PUBLISH。 */
    public void publishJob(Session session, long jobId) {
        access.requireRole(session, Role.ADMIN);
        Job job = jobDao.findById(jobId).orElse(null);
        if (job == null) {
            throw new ValidationException("岗位不存在");
        }
        requireEditableOrigin(job);
        if (!job.status().canTransitionTo(JobStatus.PUBLISHED)) {
            throw new BusinessException("BIZ-003", "当前岗位状态不允许此操作");
        }
        boolean hasRequiredSkill = jobSkillDao.listByJob(jobId).stream()
                .anyMatch(js -> js.importance() == RequirementType.REQUIRED);
        if (!hasRequiredSkill) {
            throw new BusinessException("BIZ-002", "请至少添加一个必需技能");
        }
        LocalDateTime publishedAt = JdbcTimes.now();
        tx.inTransaction(conn -> {
            jobDao.updateStatus(conn, jobId, JobStatus.PUBLISHED, publishedAt);
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("operator", session.username());
            detail.put("jobTitle", job.title());
            detail.put("action", "PUBLISH");
            auditLogDao.insert(conn, session.userId(), "JOB_PUBLISH", "job", jobId,
                    JsonUtils.toJson(detail));
            return null;
        });
    }

    /** 归档:PUBLISHED → ARCHIVED,审计 JOB_ARCHIVE。 */
    public void archiveJob(Session session, long jobId) {
        access.requireRole(session, Role.ADMIN);
        Job job = jobDao.findById(jobId).orElse(null);
        if (job == null) {
            throw new ValidationException("岗位不存在");
        }
        if (!job.status().canTransitionTo(JobStatus.ARCHIVED)) {
            throw new BusinessException("BIZ-003", "当前岗位状态不允许此操作");
        }
        tx.inTransaction(conn -> {
            jobDao.updateStatus(conn, jobId, JobStatus.ARCHIVED, job.publishedAt());
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("operator", session.username());
            detail.put("jobTitle", job.title());
            detail.put("action", "ARCHIVE");
            auditLogDao.insert(conn, session.userId(), "JOB_ARCHIVE", "job", jobId,
                    JsonUtils.toJson(detail));
            return null;
        });
    }

    /** 删除:仅 DRAFT,审计 JOB_DELETE。 */
    public void deleteJob(Session session, long jobId) {
        access.requireRole(session, Role.ADMIN);
        Job job = jobDao.findById(jobId).orElse(null);
        if (job == null) {
            throw new ValidationException("岗位不存在");
        }
        requireEditableOrigin(job);
        if (job.status() != JobStatus.DRAFT) {
            throw new BusinessException("BIZ-003", "当前岗位状态不允许此操作");
        }
        tx.inTransaction(conn -> {
            jobDao.delete(conn, jobId);
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("operator", session.username());
            detail.put("jobTitle", job.title());
            detail.put("action", "DELETE");
            auditLogDao.insert(conn, session.userId(), "JOB_DELETE", "job", jobId,
                    JsonUtils.toJson(detail));
            return null;
        });
    }

    // ------------------------------------------------------------ 内部

    // 来源摄入试点只形成封存草稿。这里给出可理解的提示；数据库另有触发器及外键兜底。
    private static boolean isIntakeSource(Job job) {
        return job.source() != null && job.source().matches("INTAKE:[1-9][0-9]{0,18}");
    }

    private static void requireEditableOrigin(Job job) {
        if (job.status() == JobStatus.DRAFT && isIntakeSource(job)) {
            throw new BusinessException("BIZ-003", "来源审核草稿已封存，不能编辑、删除或发布");
        }
    }

    private static Job withStatus(Job job, JobStatus status) {
        return new Job(job.id(), job.title(), job.categoryId(), job.companyName(), job.city(),
                job.salaryMin(), job.salaryMax(), job.educationRequirement(),
                job.graduationYearMin(), job.graduationYearMax(), job.description(),
                job.responsibilities(), job.employmentType(), job.workMode(),
                status, job.source(), job.publishedAt());
    }

    private void validateJob(Job job, List<JobSkill> skills) {
        ValidationUtils.requireLength(job.title(), "岗位名称", 2, 50);
        ValidationUtils.requireLength(job.companyName(), "用人单位名称", 2, 50);
        ValidationUtils.requireLength(job.city(), "工作城市", 2, 20);
        ValidationUtils.requireMaxLength(job.description(), "岗位描述", 2000);
        ValidationUtils.requireMaxLength(job.responsibilities(), "职责描述", 2000);
        ValidationUtils.requireSalaryRange(job.salaryMin(), job.salaryMax());
        if (job.categoryId() <= 0 || jobCategoryDao.findById(job.categoryId()).isEmpty()) {
            throw new ValidationException("岗位类别不存在");
        }
        if (job.employmentType() == null || job.workMode() == null
                || job.educationRequirement() == null) {
            throw new ValidationException("请完整选择用工类型、办公方式与学历要求");
        }
        if (job.graduationYearMin() != null && job.graduationYearMax() != null
                && job.graduationYearMin() > job.graduationYearMax()) {
            throw new ValidationException("毕业年份下限不能大于上限");
        }
        if (skills == null || skills.isEmpty()) {
            throw new BusinessException("BIZ-002", "请至少添加一个必需技能");
        }
        boolean hasRequired = skills.stream()
                .anyMatch(js -> js.importance() == RequirementType.REQUIRED);
        if (!hasRequired) {
            throw new BusinessException("BIZ-002", "请至少添加一个必需技能");
        }
        for (JobSkill js : skills) {
            ValidationUtils.requireLevel(js.minLevel());
            // P8-B(P1-5/GAP-15 关闭):技能前置存在性校验(createJob/updateJob 共用),
            // 不再让外键违规落成 DataAccessException("系统繁忙")。
            if (skillDao.findById(js.skillId()).isEmpty()) {
                throw new ValidationException("技能不存在");
            }
            if (js.weight() == null || js.weight().doubleValue() < 1.0
                    || js.weight().doubleValue() > 3.0) {
                throw new ValidationException("技能权重须为 1.0-3.0");
            }
        }
    }
}