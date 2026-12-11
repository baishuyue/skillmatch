package com.dgut.skillmatch.service;

import com.dgut.skillmatch.database.TransactionManager;
import com.dgut.skillmatch.exception.ValidationException;
import com.dgut.skillmatch.model.AccessLevel;
import com.dgut.skillmatch.model.CareerPreference;
import com.dgut.skillmatch.model.Certificate;
import com.dgut.skillmatch.model.Experience;
import com.dgut.skillmatch.model.Job;
import com.dgut.skillmatch.model.JobStatus;
import com.dgut.skillmatch.model.Major;
import com.dgut.skillmatch.model.Project;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.model.Skill;
import com.dgut.skillmatch.model.Student;
import com.dgut.skillmatch.model.StudentSkill;
import com.dgut.skillmatch.recommendation.JobRequirement;
import com.dgut.skillmatch.recommendation.MatchEngine;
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
import com.dgut.skillmatch.repository.ProjectDao;
import com.dgut.skillmatch.repository.ResumeAnalysisDao;
import com.dgut.skillmatch.repository.SkillDao;
import com.dgut.skillmatch.repository.StudentDao;
import com.dgut.skillmatch.repository.StudentSkillDao;
import com.dgut.skillmatch.resume.PiiRedactor;
import com.dgut.skillmatch.resume.ResumeDocument;
import com.dgut.skillmatch.resume.ResumeParser;
import com.dgut.skillmatch.resume.ResumeScorer;
import com.dgut.skillmatch.resume.ResumeSuggestionBuilder;
import com.dgut.skillmatch.util.JsonUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 简历诊断服务(P8-D 高级功能 §2):
 * 校验输入 → PII 脱敏(手机/邮箱/身份证/档案姓名/学号)→ 解析 → 六维打分
 * → 建议(本地模板,无大模型调用)→ 事务内落库(只存哈希+脱敏文本+分数+JSON 建议,
 * 不存原文)→ 非学生本人操作时同事务审计(RESUME_ANALYSIS_ACCESS)。
 *
 * <p>权限:诊断/删除为学生本人或管理员(老师只读——§2.12,经学生工作区
 * 查看历史时写审计);历史查看按数据级权限 READ(本人/已授权老师/管理员)。
 * 岗位契合维度复用匹配引擎公开接口(MatchEngine.compute)按相同画像/岗位口径
 * 现算总分,不落 match_results 表,不影响推荐主算法。
 */
public class ResumeAnalysisService {
    /** 简历正文字数口径:非空白字符数,下限/上限。 */
    private static final int MIN_TEXT_LENGTH = 100;
    private static final int MAX_TEXT_LENGTH = 5000;
    /** 脱敏预览长度。 */
    private static final int PREVIEW_LENGTH = 120;
    /** 历史上限。 */
    private static final int HISTORY_LIMIT = 50;

    private final AccessService access;
    private final TransactionManager tx;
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
    private final SkillDao skillDao;
    private final ResumeAnalysisDao resumeAnalysisDao;
    private final AuditLogDao auditLogDao;

    public ResumeAnalysisService(AccessService access, TransactionManager tx,
                                  StudentDao studentDao, MajorDao majorDao,
                                  StudentSkillDao studentSkillDao, ProjectDao projectDao,
                                  ExperienceDao experienceDao, CertificateDao certificateDao,
                                  CareerPreferenceDao careerPreferenceDao, JobDao jobDao,
                                  JobSkillDao jobSkillDao, JobMajorDao jobMajorDao,
                                  JobCategoryDao jobCategoryDao, SkillDao skillDao,
                                  ResumeAnalysisDao resumeAnalysisDao, AuditLogDao auditLogDao) {
        this.access = access;
        this.tx = tx;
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
        this.skillDao = skillDao;
        this.resumeAnalysisDao = resumeAnalysisDao;
        this.auditLogDao = auditLogDao;
    }

    /**
     * 诊断结果(§2.10 展示用):记录 id、总分、缺失关键词、3-5 条建议、
     * 改写示例与脱敏文本预览(不回传原文)。
     */
    public record AnalysisOutcome(long analysisId, String jobTitle, double score,
                                   List<Double> dimensionValues,
                                   List<String> missingKeywords, List<String> suggestions,
                                   String rewriteOriginal, String rewriteExample,
                                   String redactedPreview) {
    }

    /** 诊断入口:学生本人或管理员代发(老师只读,§2.12)。 */
    public AnalysisOutcome analyze(Session session, long studentId, long jobId,
                                    String resumeText) {
        access.requireRole(session, Role.STUDENT, Role.ADMIN);
        access.checkStudentAccess(session, studentId, AccessLevel.GENERATE);

        String raw = resumeText == null ? "" : resumeText;
        int textLength = countNonBlank(raw);
        if (textLength < MIN_TEXT_LENGTH || textLength > MAX_TEXT_LENGTH) {
            throw new ValidationException(
                    "简历文本须为 " + MIN_TEXT_LENGTH + "-" + MAX_TEXT_LENGTH + " 字(当前 "
                            + textLength + " 字,按不含空白字符计)");
        }
        Student student = studentDao.findById(studentId)
                .orElseThrow(() -> new ValidationException("学生档案不存在"));
        Job job = jobDao.findById(jobId)
                .orElseThrow(() -> new ValidationException("岗位不存在"));
        if (job.status() != JobStatus.PUBLISHED) {
            throw new ValidationException("岗位不存在或未发布");
        }

        // 岗位契合维度:复用匹配引擎公开口径(纯计算,无 DB 写)。
        StudentProfile profile = loadProfile(studentId);
        JobRequirement requirement = buildRequirement(job);
        double matchTotal = MatchEngine.compute(0, studentId, profile, requirement)
                .totalScore().doubleValue();

        // 脱敏 → 原文哈希 → 解析(脱敏文本)→ 打分 → 建议。
        String redacted = PiiRedactor.redact(raw, student.name(), student.studentNo());
        String resumeHash = sha256Hex(raw);
        ResumeDocument doc = ResumeParser.parse(redacted, skillDao.list(true));
        ResumeScorer.Score score = ResumeScorer.score(doc,
                requirement.requiredSkills(), requirement.preferredSkills(), matchTotal);
        String topSkillName = requirement.requiredSkills().stream()
                .max(Comparator.comparingDouble(js -> js.weight().doubleValue()))
                .map(js -> js.skillName())
                .orElse("");
        ResumeSuggestionBuilder.Advice advice = ResumeSuggestionBuilder.build(
                doc, score, requirement.requiredSkills(), requirement.preferredSkills(),
                topSkillName);

        long analysisId = tx.inTransaction(conn -> {
            long id = resumeAnalysisDao.insert(conn, session.userId(), studentId, jobId,
                    resumeHash, redacted, score.total(),
                    advice.missingKeywords(), advice.suggestions());
            if (session.role() != Role.STUDENT) {
                audit(conn, session, studentId, "ANALYZE", id, job.title());
            }
            return id;
        });
        List<Double> dimensionValues = List.of(score.sectionCompleteness(),
                score.keywordCoverage(), score.evidenceQuality(),
                score.expressionQuality(), score.formatScore(), score.jobFit());
        return new AnalysisOutcome(analysisId, job.title(), score.total(), dimensionValues,
                advice.missingKeywords(), advice.suggestions(),
                advice.rewriteOriginal(), advice.rewriteExample(), preview(redacted));
    }

    /** 历史查看(§2.11):本人/已授权老师(审计)/管理员,最新在前。 */
    public List<ResumeAnalysisDao.ResumeAnalysisRow> listHistory(Session session,
                                                                  long studentId) {
        access.checkStudentAccess(session, studentId, AccessLevel.READ);
        if (session.role() != Role.STUDENT) {
            tx.inTransaction(conn -> {
                audit(conn, session, studentId, "LIST_HISTORY", null, null);
                return null;
            });
        }
        return resumeAnalysisDao.listByStudent(studentId, HISTORY_LIMIT);
    }

    /**
     * 删除本人记录(管理员可删任意);老师不可删(只读)。
     * 归属按诊断对象学生(student_id)判定:管理员代发的记录行 user_id 是管理员,
     * 但 student_id 是学生本人 → 学生本人可删(D-01);非本人且非管理员 → AUTH-005。
     */
    public void delete(Session session, long analysisId) {
        access.requireRole(session, Role.STUDENT, Role.ADMIN);
        ResumeAnalysisDao.ResumeAnalysisRow row = resumeAnalysisDao.findById(analysisId)
                .orElseThrow(() -> new ValidationException("诊断记录不存在"));
        boolean own = row.userId() == session.userId()
                || (row.studentId() != null
                && studentDao.findByUserId(session.userId())
                        .map(s -> s.id() == row.studentId()).orElse(false));
        if (session.role() != Role.ADMIN && !own) {
            throw new com.dgut.skillmatch.exception.AuthorizationException(
                    "AUTH-005", "只能删除本人的诊断记录");
        }
        if (session.role() == Role.ADMIN && !own) {
            tx.inTransaction(conn -> {
                resumeAnalysisDao.delete(conn, analysisId);
                audit(conn, session, row.studentId() == null ? 0 : row.studentId(),
                        "DELETE", analysisId, row.jobTitle());
                return null;
            });
        } else {
            tx.inTransaction(conn -> {
                resumeAnalysisDao.delete(conn, analysisId);
                return null;
            });
        }
    }

    // ------------------------------------------------------------ 内部

    /** 非本人(老师/管理员)操作审计:action 列为自由文本,统一 RESUME_ANALYSIS_ACCESS。 */
    private void audit(java.sql.Connection conn, Session session, long studentId,
                        String action, Long analysisId, String jobTitle)
            throws java.sql.SQLException {
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("operator", session.username());
        detail.put("operatorRole", session.role().name());
        detail.put("studentId", studentId);
        detail.put("action", action);
        if (jobTitle != null) {
            detail.put("jobTitle", jobTitle);
        }
        if (analysisId != null) {
            detail.put("analysisId", analysisId);
        }
        auditLogDao.insert(conn, session.userId(), "RESUME_ANALYSIS_ACCESS",
                "resume", analysisId, JsonUtils.toJson(detail));
    }

    /** 画像快照(与推荐口径一致,事务外读取)。 */
    private StudentProfile loadProfile(long studentId) {
        Student student = studentDao.findById(studentId)
                .orElseThrow(() -> new ValidationException("学生档案不存在"));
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

    private JobRequirement buildRequirement(Job job) {
        String categoryName = jobCategoryDao.findById(job.categoryId())
                .map(c -> c.name()).orElse("");
        return new JobRequirement(job, categoryName,
                jobSkillDao.listByJob(job.id()), jobMajorDao.listByJob(job.id()));
    }

    private static int countNonBlank(String raw) {
        return (int) raw.chars().filter(c -> !Character.isWhitespace(c)).count();
    }

    private static String preview(String redacted) {
        String s = redacted.replaceAll("\\s+", " ").strip();
        if (s.length() > PREVIEW_LENGTH) {
            s = s.substring(0, PREVIEW_LENGTH) + "……";
        }
        return s;
    }

    private static String sha256Hex(String raw) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(raw.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }
}