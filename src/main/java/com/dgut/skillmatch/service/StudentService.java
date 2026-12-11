package com.dgut.skillmatch.service;

import com.dgut.skillmatch.database.TransactionManager;
import com.dgut.skillmatch.exception.AuthorizationException;
import com.dgut.skillmatch.exception.ValidationException;
import com.dgut.skillmatch.model.AccessLevel;
import com.dgut.skillmatch.model.CareerPreference;
import com.dgut.skillmatch.model.Certificate;
import com.dgut.skillmatch.model.EducationLevel;
import com.dgut.skillmatch.model.EmploymentType;
import com.dgut.skillmatch.model.Experience;
import com.dgut.skillmatch.model.Major;
import com.dgut.skillmatch.model.Project;
import com.dgut.skillmatch.model.RemotePreference;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.model.Skill;
import com.dgut.skillmatch.model.SkillProficiency;
import com.dgut.skillmatch.model.SkillStatus;
import com.dgut.skillmatch.model.Student;
import com.dgut.skillmatch.repository.AuditLogDao;
import com.dgut.skillmatch.repository.CareerPreferenceDao;
import com.dgut.skillmatch.repository.CertificateDao;
import com.dgut.skillmatch.repository.ExperienceDao;
import com.dgut.skillmatch.repository.JobCategoryDao;
import com.dgut.skillmatch.repository.MajorDao;
import com.dgut.skillmatch.repository.ProjectDao;
import com.dgut.skillmatch.repository.SkillDao;
import com.dgut.skillmatch.repository.StudentDao;
import com.dgut.skillmatch.repository.StudentSkillDao;
import com.dgut.skillmatch.util.JsonUtils;
import com.dgut.skillmatch.util.ValidationUtils;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 学生画像服务:本人维护 + 管理员代维护(审计)。
 * 辅导员只有查看权(READ,在 AccessService 拦截 EDIT)。
 */
public class StudentService {
    private final AccessService access;
    private final TransactionManager tx;
    private final StudentDao studentDao;
    private final MajorDao majorDao;
    private final StudentSkillDao studentSkillDao;
    private final SkillDao skillDao;
    private final ProjectDao projectDao;
    private final ExperienceDao experienceDao;
    private final CertificateDao certificateDao;
    private final CareerPreferenceDao careerPreferenceDao;
    private final JobCategoryDao jobCategoryDao;
    private final AuditLogDao auditLogDao;

    public StudentService(AccessService access, TransactionManager tx, StudentDao studentDao,
                          MajorDao majorDao, StudentSkillDao studentSkillDao, SkillDao skillDao,
                          ProjectDao projectDao, ExperienceDao experienceDao,
                          CertificateDao certificateDao,
                          CareerPreferenceDao careerPreferenceDao, JobCategoryDao jobCategoryDao,
                          AuditLogDao auditLogDao) {
        this.access = access;
        this.tx = tx;
        this.studentDao = studentDao;
        this.majorDao = majorDao;
        this.studentSkillDao = studentSkillDao;
        this.skillDao = skillDao;
        this.projectDao = projectDao;
        this.experienceDao = experienceDao;
        this.certificateDao = certificateDao;
        this.careerPreferenceDao = careerPreferenceDao;
        this.jobCategoryDao = jobCategoryDao;
        this.auditLogDao = auditLogDao;
    }

    /** 视角:本人可编辑 / 辅导员只读(隐藏联系方式与授权开关)/ 管理员代维护。 */
    public enum ViewMode {
        OWN, READ_ONLY, ADMIN_EDIT;

        public String banner() {
            switch (this) {
                case READ_ONLY:
                    return "辅导员查看模式(只读)";
                case ADMIN_EDIT:
                    return "管理员代维护模式";
                default:
                    return "";
            }
        }
    }

    /** 能力画像视图(E.3/E.4 数据源)。 */
    public record ProfileView(Student student, String majorName,
                               List<SkillProficiency> skills, List<Project> projects,
                               List<Experience> experiences, List<Certificate> certificates,
                               Optional<CareerPreference> preference, ViewMode viewMode) {
    }

    public ProfileView getProfileView(Session session, long studentId) {
        access.checkStudentAccess(session, studentId, AccessLevel.READ);
        Student student = studentDao.findById(studentId).orElse(null);
        if (student == null) {
            throw new AuthorizationException("AUTH-005", "你没有权限查看该学生的信息");
        }
        Major major = student.majorId() == null
                ? null : majorDao.findById(student.majorId()).orElse(null);
        ViewMode mode = switch (session.role()) {
            case ADMIN -> ViewMode.ADMIN_EDIT;
            case ADVISOR -> ViewMode.READ_ONLY;
            default -> ViewMode.OWN;
        };
        return new ProfileView(student, major == null ? null : major.name(),
                studentSkillDao.listByStudentWithNames(studentId),
                projectDao.listByStudent(studentId),
                experienceDao.listByStudent(studentId),
                certificateDao.listByStudent(studentId),
                careerPreferenceDao.findByStudent(studentId),
                mode);
    }

    /** 学生本人改档案。 */
    public void updateOwnProfile(Session session, String name, Long majorId, String grade,
                                  EducationLevel educationLevel, Integer graduationYear,
                                  String bio) {
        access.requireRole(session, Role.STUDENT);
        ValidationUtils.requireRealName(name);
        ValidationUtils.requireGraduationYear(graduationYear);
        // P8-B(P1-6/GAP-12):年级 ≤20、个人简介 ≤1000,超长在本人维护路径即拒。
        ValidationUtils.requireMaxLength(grade, "年级", ValidationUtils.GRADE_MAX_LENGTH);
        ValidationUtils.requireMaxLength(bio, "个人简介", ValidationUtils.BIO_MAX_LENGTH);
        if (educationLevel == null) {
            throw new ValidationException("请选择学历层次");
        }
        Student own = ownStudent(session);
        if (majorId != null && majorDao.findById(majorId).isEmpty()) {
            throw new ValidationException("专业不存在");
        }
        tx.inTransaction(conn -> {
            studentDao.update(conn, own.id(), name.trim(), majorId,
                    grade == null ? null : grade.trim(), educationLevel, graduationYear,
                    bio == null ? null : bio.trim());
            return null;
        });
    }

    /** 授权开关仅学生本人可改(辅导员无权代改,管理员也不代改)。 */
    public void updateShareFlag(Session session, boolean share) {
        access.requireRole(session, Role.STUDENT);
        Student own = ownStudent(session);
        tx.inTransaction(conn -> {
            studentDao.updateShareFlag(conn, own.id(), share);
            return null;
        });
    }

    /** 管理员代维护档案:同一事务写审计(PROFILE_MAINTENANCE)。 */
    public void adminUpdateProfile(Session session, long studentId, String name, Long majorId,
                                    String grade, EducationLevel educationLevel,
                                    Integer graduationYear, String bio) {
        access.requireRole(session, Role.ADMIN);
        access.checkStudentAccess(session, studentId, AccessLevel.EDIT);
        ValidationUtils.requireRealName(name);
        ValidationUtils.requireGraduationYear(graduationYear);
        // P8-B(P1-6/GAP-12):年级 ≤20、个人简介 ≤1000,超长在管理员代维护路径同样拒。
        ValidationUtils.requireMaxLength(grade, "年级", ValidationUtils.GRADE_MAX_LENGTH);
        ValidationUtils.requireMaxLength(bio, "个人简介", ValidationUtils.BIO_MAX_LENGTH);
        if (educationLevel == null) {
            throw new ValidationException("请选择学历层次");
        }
        if (majorId != null && majorDao.findById(majorId).isEmpty()) {
            throw new ValidationException("专业不存在");
        }
        tx.inTransaction(conn -> {
            studentDao.update(conn, studentId, name.trim(), majorId,
                    grade == null ? null : grade.trim(), educationLevel, graduationYear,
                    bio == null ? null : bio.trim());
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("operator", session.username());
            detail.put("operatorRole", "ADMIN");
            detail.put("studentId", studentId);
            detail.put("action", "UPDATE_PROFILE");
            auditLogDao.insert(conn, session.userId(), "PROFILE_MAINTENANCE",
                    "student", studentId, JsonUtils.toJson(detail));
            return null;
        });
    }

    /** 管理员代维护子项(技能/项目/实习/证书/偏好)时同事务写审计;本人维护不写。 */
    private void auditIfAdmin(java.sql.Connection conn, Session session,
                               long studentId, String action) throws java.sql.SQLException {
        if (session.role() != Role.ADMIN) {
            return;
        }
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("operator", session.username());
        detail.put("operatorRole", "ADMIN");
        detail.put("studentId", studentId);
        detail.put("action", action);
        auditLogDao.insert(conn, session.userId(), "PROFILE_MAINTENANCE",
                "student", studentId, JsonUtils.toJson(detail));
    }

    // ------------------------------------------------------------ 技能

    public void upsertSkill(Session session, long studentId, long skillId,
                            int level, String evidence) {
        access.requireRole(session, Role.STUDENT, Role.ADMIN);
        access.checkStudentAccess(session, studentId, AccessLevel.EDIT);
        ValidationUtils.requireLevel(level);
        ValidationUtils.requireMaxLength(evidence, "技能佐证", 200);
        Skill skill = skillDao.findById(skillId).orElse(null);
        if (skill == null) {
            throw new ValidationException("技能不存在");
        }
        if (skill.status() == SkillStatus.DISABLED) {
            throw new ValidationException("该技能已停用,不能添加");
        }
        tx.inTransaction(conn -> {
            studentSkillDao.upsert(conn, studentId, skillId, level,
                    evidence == null ? null : evidence.trim());
            auditIfAdmin(conn, session, studentId, "UPSERT_SKILL");
            return null;
        });
    }

    public void removeSkill(Session session, long studentId, long skillId) {
        access.requireRole(session, Role.STUDENT, Role.ADMIN);
        access.checkStudentAccess(session, studentId, AccessLevel.EDIT);
        tx.inTransaction(conn -> {
            studentSkillDao.delete(conn, studentId, skillId);
            auditIfAdmin(conn, session, studentId, "REMOVE_SKILL");
            return null;
        });
    }

    // ------------------------------------------------------------ 项目

    public void saveProject(Session session, long studentId, Long id, String name,
                            String role, String techStack, String description,
                            LocalDate start, LocalDate end, String url) {
        access.requireRole(session, Role.STUDENT, Role.ADMIN);
        access.checkStudentAccess(session, studentId, AccessLevel.EDIT);
        ValidationUtils.requireLength(name, "项目名称", 2, 50);
        ValidationUtils.requireMaxLength(role, "担任角色", 30);
        ValidationUtils.requireMaxLength(techStack, "技术栈", 200);
        ValidationUtils.requireMaxLength(description, "项目描述", 500);
        ValidationUtils.requireMaxLength(url, "项目链接", 200);
        validateDateRange(start, end);
        tx.inTransaction(conn -> {
            String startText = start == null ? null : start.toString();
            String endText = end == null ? null : end.toString();
            if (id == null) {
                projectDao.insert(conn, studentId, name.trim(),
                        role == null ? null : role.trim(),
                        techStack == null ? null : techStack.trim(),
                        description == null ? null : description.trim(),
                        startText, endText,
                        url == null ? null : url.trim());
            } else {
                requireOwnProject(studentId, id);
                projectDao.update(conn, id, name.trim(),
                        role == null ? null : role.trim(),
                        techStack == null ? null : techStack.trim(),
                        description == null ? null : description.trim(),
                        startText, endText,
                        url == null ? null : url.trim());
            }
            auditIfAdmin(conn, session, studentId, "SAVE_PROJECT");
            return null;
        });
    }

    public void deleteProject(Session session, long studentId, long id) {
        access.requireRole(session, Role.STUDENT, Role.ADMIN);
        access.checkStudentAccess(session, studentId, AccessLevel.EDIT);
        requireOwnProject(studentId, id);
        tx.inTransaction(conn -> {
            projectDao.delete(conn, id);
            auditIfAdmin(conn, session, studentId, "DELETE_PROJECT");
            return null;
        });
    }

    // ------------------------------------------------------------ 实习

    public void saveExperience(Session session, long studentId, Long id, String company,
                               String position, LocalDate start, LocalDate end,
                               String description) {
        access.requireRole(session, Role.STUDENT, Role.ADMIN);
        access.checkStudentAccess(session, studentId, AccessLevel.EDIT);
        ValidationUtils.requireLength(company, "用人单位名称", 2, 50);
        ValidationUtils.requireLength(position, "岗位名称", 2, 50);
        ValidationUtils.requireMaxLength(description, "工作内容", 500);
        validateDateRange(start, end);
        tx.inTransaction(conn -> {
            String startText = start == null ? null : start.toString();
            String endText = end == null ? null : end.toString();
            if (id == null) {
                experienceDao.insert(conn, studentId, company.trim(), position.trim(),
                        startText, endText, description == null ? null : description.trim());
            } else {
                requireOwnExperience(studentId, id);
                experienceDao.update(conn, id, company.trim(), position.trim(),
                        startText, endText, description == null ? null : description.trim());
            }
            auditIfAdmin(conn, session, studentId, "SAVE_EXPERIENCE");
            return null;
        });
    }

    public void deleteExperience(Session session, long studentId, long id) {
        access.requireRole(session, Role.STUDENT, Role.ADMIN);
        access.checkStudentAccess(session, studentId, AccessLevel.EDIT);
        requireOwnExperience(studentId, id);
        tx.inTransaction(conn -> {
            experienceDao.delete(conn, id);
            auditIfAdmin(conn, session, studentId, "DELETE_EXPERIENCE");
            return null;
        });
    }

    // ------------------------------------------------------------ 证书

    public void addCertificate(Session session, long studentId, String name, String issuer,
                                LocalDate obtained, String score) {
        access.requireRole(session, Role.STUDENT, Role.ADMIN);
        access.checkStudentAccess(session, studentId, AccessLevel.EDIT);
        ValidationUtils.requireLength(name, "证书名称", 2, 50);
        ValidationUtils.requireLength(issuer, "颁发机构", 2, 50);
        ValidationUtils.requireMaxLength(score, "成绩", 30);
        tx.inTransaction(conn -> {
            certificateDao.insert(conn, studentId, name.trim(), issuer.trim(),
                    obtained == null ? null : obtained.toString(),
                    score == null ? null : score.trim());
            auditIfAdmin(conn, session, studentId, "ADD_CERTIFICATE");
            return null;
        });
    }

    public void removeCertificate(Session session, long studentId, long id) {
        access.requireRole(session, Role.STUDENT, Role.ADMIN);
        access.checkStudentAccess(session, studentId, AccessLevel.EDIT);
        requireOwnCertificate(studentId, id);
        tx.inTransaction(conn -> {
            certificateDao.delete(conn, id);
            auditIfAdmin(conn, session, studentId, "REMOVE_CERTIFICATE");
            return null;
        });
    }

    // ------------------------------------------------------------ 求职偏好

    public void savePreference(Session session, long studentId, Long preferredCategoryId,
                                String preferredCity, Integer salaryMin, Integer salaryMax,
                                EmploymentType employmentType,
                                RemotePreference remotePreference, String notes) {
        access.requireRole(session, Role.STUDENT, Role.ADMIN);
        access.checkStudentAccess(session, studentId, AccessLevel.EDIT);
        ValidationUtils.requireSalaryRange(salaryMin, salaryMax);
        ValidationUtils.requireMaxLength(preferredCity, "期望城市", 20);
        ValidationUtils.requireMaxLength(notes, "备注", 200);
        // P8-B(P1-5/GAP-15 关闭):岗位类别前置存在性校验,
        // 不再让外键违规落成 DataAccessException("系统繁忙")。
        if (preferredCategoryId != null
                && jobCategoryDao.findById(preferredCategoryId).isEmpty()) {
            throw new ValidationException("岗位类别不存在");
        }
        tx.inTransaction(conn -> {
            careerPreferenceDao.upsert(conn, new CareerPreference(studentId,
                    preferredCategoryId,
                    preferredCity == null ? null : preferredCity.trim(),
                    salaryMin, salaryMax,
                    employmentType == null ? EmploymentType.BOTH : employmentType,
                    remotePreference == null ? RemotePreference.ANY : remotePreference,
                    notes == null ? null : notes.trim()));
            auditIfAdmin(conn, session, studentId, "SAVE_PREFERENCE");
            return null;
        });
    }

    // ------------------------------------------------------------ 公共查询

    /** 学生端可选专业列表(注册/编辑档案下拉)。 */
    public List<Major> listMajors() {
        return majorDao.list();
    }

    /** 学生端可添加技能列表(仅 ACTIVE)。 */
    public List<Skill> listActiveSkills() {
        return skillDao.list(true);
    }

    /** 辅导员端:可见学生列表(share=1)。 */
    public List<StudentDao.StudentListItem> listSharedStudents(Session session) {
        access.requireRole(session, Role.ADVISOR);
        return studentDao.listSharedWithAdvisor();
    }

    /** 管理员端:全部学生列表。 */
    public List<StudentDao.StudentListItem> listAllStudents(Session session) {
        access.requireRole(session, Role.ADMIN);
        return studentDao.listAll();
    }

    // ------------------------------------------------------------ 内部

    private Student ownStudent(Session session) {
        return studentDao.findByUserId(session.userId())
                .orElseThrow(() -> new AuthorizationException("AUTH-005",
                        "你没有权限查看该学生的信息"));
    }

    private void requireOwnProject(long studentId, long projectId) {
        Project project = projectDao.findById(projectId).orElse(null);
        if (project == null || project.studentId() != studentId) {
            throw new ValidationException("项目不存在");
        }
    }

    private void requireOwnExperience(long studentId, long experienceId) {
        Experience experience = experienceDao.findById(experienceId).orElse(null);
        if (experience == null || experience.studentId() != studentId) {
            throw new ValidationException("实习经历不存在");
        }
    }

    private void requireOwnCertificate(long studentId, long certificateId) {
        boolean found = certificateDao.listByStudent(studentId).stream()
                .anyMatch(c -> c.id() == certificateId);
        if (!found) {
            throw new ValidationException("证书不存在");
        }
    }

    private static void validateDateRange(LocalDate start, LocalDate end) {
        if (start != null && end != null && start.isAfter(end)) {
            throw new ValidationException("开始时间不能晚于结束时间");
        }
    }
}