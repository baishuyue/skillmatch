package com.dgut.skillmatch.service;

import com.dgut.skillmatch.exception.ValidationException;
import com.dgut.skillmatch.model.CareerPreference;
import com.dgut.skillmatch.model.Certificate;
import com.dgut.skillmatch.model.EducationLevel;
import com.dgut.skillmatch.model.Experience;
import com.dgut.skillmatch.model.Job;
import com.dgut.skillmatch.model.JobSkill;
import com.dgut.skillmatch.model.JobStatus;
import com.dgut.skillmatch.model.Major;
import com.dgut.skillmatch.model.Project;
import com.dgut.skillmatch.model.RequirementType;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.model.SkillProficiency;
import com.dgut.skillmatch.model.Student;
import com.dgut.skillmatch.repository.CareerPreferenceDao;
import com.dgut.skillmatch.repository.CertificateDao;
import com.dgut.skillmatch.repository.ExperienceDao;
import com.dgut.skillmatch.repository.JobCategoryDao;
import com.dgut.skillmatch.repository.JobDao;
import com.dgut.skillmatch.repository.JobSkillDao;
import com.dgut.skillmatch.repository.MajorDao;
import com.dgut.skillmatch.repository.ProjectDao;
import com.dgut.skillmatch.repository.StudentDao;
import com.dgut.skillmatch.repository.StudentSkillDao;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 简历导出服务(P8 高级功能 F-03):把学生画像渲染成
 * Markdown / HTML 简历文本(文件保存与导出审计在 UI 层两步走完成)。
 *
 * <p>权限:仅学生本人(教师/管理员经工作区只读画像,不提供代导出);
 * 取数全部按会话本人 userId 反查档案。目标岗位可选:
 * 给定时须存在且已发布;不给定时按求职偏好渲染求职意向。
 *
 * <p>隐私口径:导出内容只来自学生画像字段(姓名/专业/年级/学历/
 * 技能/项目/实习/证书/偏好),不含手机号、邮箱、学号
 * (数据模型本身无手机/邮箱;学号不进简历)。个人简介(bio)
 * 属用户主动填写内容,按原文导出。
 */
public class ResumeExportService {
    /** 月份口径:项目/实习时间段与证书取得时间用 yyyy-MM。 */
    private static final DateTimeFormatter MONTH =
            DateTimeFormatter.ofPattern("yyyy-MM");

    private final AccessService access;
    private final StudentDao studentDao;
    private final MajorDao majorDao;
    private final StudentSkillDao studentSkillDao;
    private final ProjectDao projectDao;
    private final ExperienceDao experienceDao;
    private final CertificateDao certificateDao;
    private final CareerPreferenceDao careerPreferenceDao;
    private final JobDao jobDao;
    private final JobCategoryDao jobCategoryDao;
    private final JobSkillDao jobSkillDao;

    public ResumeExportService(AccessService access, StudentDao studentDao,
                                MajorDao majorDao, StudentSkillDao studentSkillDao,
                                ProjectDao projectDao, ExperienceDao experienceDao,
                                CertificateDao certificateDao,
                                CareerPreferenceDao careerPreferenceDao,
                                JobDao jobDao, JobCategoryDao jobCategoryDao,
                                JobSkillDao jobSkillDao) {
        this.access = access;
        this.studentDao = studentDao;
        this.majorDao = majorDao;
        this.studentSkillDao = studentSkillDao;
        this.projectDao = projectDao;
        this.experienceDao = experienceDao;
        this.certificateDao = certificateDao;
        this.careerPreferenceDao = careerPreferenceDao;
        this.jobDao = jobDao;
        this.jobCategoryDao = jobCategoryDao;
        this.jobSkillDao = jobSkillDao;
    }

    /**
     * 导出素材:会话本人画像 + 目标岗位(可空)+ 求职意向文案。
     * 渲染(toMarkdown/toHtml)为纯计算,不再访问数据库。
     */
    public record ResumeData(Student student, String majorName,
                             List<SkillProficiency> skills, List<Project> projects,
                             List<Experience> experiences, List<Certificate> certificates,
                             CareerPreference preference, Job targetJob,
                             List<JobSkill> jobSkills, String intentText) {
    }

    /** 取数:仅学生本人;目标岗位须存在且已发布(否则 ValidationException)。 */
    public ResumeData load(Session session, Long targetJobId) {
        access.requireRole(session, Role.STUDENT);
        Student student = studentDao.findByUserId(session.userId())
                .orElseThrow(() -> new ValidationException("当前账号没有学生档案"));
        Job job = null;
        List<JobSkill> jobSkills = List.of();
        if (targetJobId != null) {
            job = jobDao.findById(targetJobId)
                    .orElseThrow(() -> new ValidationException("目标岗位不存在"));
            if (job.status() != JobStatus.PUBLISHED) {
                throw new ValidationException("目标岗位不存在或未发布");
            }
            jobSkills = jobSkillDao.listByJob(job.id());
        }
        String majorName = student.majorId() == null
                ? null : majorDao.findById(student.majorId()).map(Major::name).orElse(null);
        CareerPreference preference =
                careerPreferenceDao.findByStudent(student.id()).orElse(null);
        String intentText = resolveIntent(job, preference);
        return new ResumeData(student, majorName,
                studentSkillDao.listByStudentWithNames(student.id()),
                projectDao.listByStudent(student.id()),
                experienceDao.listByStudent(student.id()),
                certificateDao.listByStudent(student.id()),
                preference, job, jobSkills, intentText);
    }

    /** 渲染 Markdown(.md):一级标题为姓名,各分节按画像填充,空节跳过。 */
    public String toMarkdown(ResumeData data) {
        StringBuilder md = new StringBuilder();
        md.append("# ").append(displayName(data)).append("\n\n");
        md.append("求职意向:").append(data.intentText()).append("\n");

        List<String> basics = basicInfoLines(data);
        if (!basics.isEmpty()) {
            md.append("\n## 基本信息\n");
            for (String line : basics) {
                md.append("- ").append(line).append("\n");
            }
        }

        List<SkillProficiency> skills = orderedSkills(data);
        if (!skills.isEmpty()) {
            md.append("\n## 技能\n");
            for (SkillProficiency skill : skills) {
                md.append("- ").append(skill.skillName())
                        .append("(").append(skill.level()).append(" 级)\n");
            }
        }

        if (!data.projects().isEmpty()) {
            md.append("\n## 项目\n");
            for (Project project : data.projects()) {
                md.append("### ").append(project.name());
                if (notBlank(project.role())) {
                    md.append("(").append(project.role()).append(")");
                }
                md.append("\n");
                appendPeriod(md, project.startDate(), project.endDate());
                appendBullets(md, projectDescriptionLines(project));
            }
        }

        if (!data.experiences().isEmpty()) {
            md.append("\n## 实习\n");
            for (Experience experience : data.experiences()) {
                md.append("### ").append(experience.company());
                if (notBlank(experience.position())) {
                    md.append(" · ").append(experience.position());
                }
                md.append("\n");
                appendPeriod(md, experience.startDate(), experience.endDate());
                appendBullets(md, descriptionLines(experience.description()));
            }
        }

        if (!data.certificates().isEmpty()) {
            md.append("\n## 证书\n");
            for (Certificate certificate : data.certificates()) {
                md.append("- ").append(certificate.name());
                String meta = certificateMeta(certificate);
                if (!meta.isEmpty()) {
                    md.append("(").append(meta).append(")");
                }
                md.append("\n");
            }
        }
        return md.toString();
    }

    /** 渲染 HTML(.html,浏览器可打开/打印):XHTML 良构,动态文本全部转义。 */
    public String toHtml(ResumeData data) {
        StringBuilder html = new StringBuilder();
        html.append("<!DOCTYPE html>\n");
        html.append("<html lang=\"zh-CN\">\n<head>\n");
        html.append("<meta charset=\"UTF-8\"/>\n");
        html.append("<title>").append(escapeHtml(displayName(data)))
                .append(" - 简历</title>\n");
        html.append("<style>\n")
                .append("body{font-family:\"Microsoft YaHei\",\"PingFang SC\",sans-serif;")
                .append("max-width:760px;margin:32px auto;padding:0 16px;color:#222}\n")
                .append("h1{margin-bottom:4px}\n")
                .append(".intent{color:#555;margin-top:0}\n")
                .append("h2{border-bottom:1px solid #ddd;padding-bottom:4px;margin-top:28px}\n")
                .append("h3{margin-bottom:4px}\n")
                .append("ul{margin-top:4px}\n")
                .append("footer{margin-top:40px;color:#999;font-size:12px}\n")
                .append("</style>\n</head>\n<body>\n");
        html.append("<h1>").append(escapeHtml(displayName(data))).append("</h1>\n");
        html.append("<p class=\"intent\">求职意向:")
                .append(escapeHtml(data.intentText())).append("</p>\n");

        List<String> basics = basicInfoLines(data);
        if (!basics.isEmpty()) {
            html.append("<section><h2>基本信息</h2><ul>\n");
            for (String line : basics) {
                html.append("<li>").append(escapeHtml(line)).append("</li>\n");
            }
            html.append("</ul></section>\n");
        }

        List<SkillProficiency> skills = orderedSkills(data);
        if (!skills.isEmpty()) {
            html.append("<section><h2>技能</h2><ul>\n");
            for (SkillProficiency skill : skills) {
                html.append("<li>").append(escapeHtml(skill.skillName()
                        + "(" + skill.level() + " 级)")).append("</li>\n");
            }
            html.append("</ul></section>\n");
        }

        if (!data.projects().isEmpty()) {
            html.append("<section><h2>项目</h2>\n");
            for (Project project : data.projects()) {
                String heading = project.name()
                        + (notBlank(project.role()) ? "(" + project.role() + ")" : "");
                html.append("<h3>").append(escapeHtml(heading)).append("</h3><ul>\n");
                appendHtmlPeriod(html, project.startDate(), project.endDate());
                appendHtmlBullets(html, projectDescriptionLines(project));
                html.append("</ul>\n");
            }
            html.append("</section>\n");
        }

        if (!data.experiences().isEmpty()) {
            html.append("<section><h2>实习</h2>\n");
            for (Experience experience : data.experiences()) {
                String heading = experience.company()
                        + (notBlank(experience.position())
                        ? " · " + experience.position() : "");
                html.append("<h3>").append(escapeHtml(heading)).append("</h3><ul>\n");
                appendHtmlPeriod(html, experience.startDate(), experience.endDate());
                appendHtmlBullets(html, descriptionLines(experience.description()));
                html.append("</ul>\n");
            }
            html.append("</section>\n");
        }

        if (!data.certificates().isEmpty()) {
            html.append("<section><h2>证书</h2><ul>\n");
            for (Certificate certificate : data.certificates()) {
                String meta = certificateMeta(certificate);
                String line = certificate.name()
                        + (meta.isEmpty() ? "" : "(" + meta + ")");
                html.append("<li>").append(escapeHtml(line)).append("</li>\n");
            }
            html.append("</ul></section>\n");
        }

        html.append("<footer>由 SkillMatch 生成;导出文件含个人信息,请妥善保管。</footer>\n");
        html.append("</body>\n</html>\n");
        return html.toString();
    }

    // ------------------------------------------------------------ 取材

    /** 岗位要求技能排前(REQUIRED 先于 PREFERRED),组内按等级降序、名称。 */
    private static List<SkillProficiency> orderedSkills(ResumeData data) {
        Map<Long, Integer> priority = new HashMap<>();
        for (JobSkill js : data.jobSkills()) {
            priority.put(js.skillId(),
                    js.importance() == RequirementType.REQUIRED ? 0 : 1);
        }
        return data.skills().stream()
                .sorted(Comparator
                        .comparing((SkillProficiency s) ->
                                priority.getOrDefault(s.skillId(), 2))
                        .thenComparing(Comparator
                                .comparingInt(SkillProficiency::level).reversed())
                        .thenComparing(SkillProficiency::skillName))
                .toList();
    }

    /** 姓名(档案名为空时回退登录名)。 */
    private static String displayName(ResumeData data) {
        return notBlank(data.student().name()) ? data.student().name()
                : data.student().studentNo();
    }

    /** 求职意向:目标岗位标题 > 偏好类别名 > 未填写提示。 */
    /** 求职意向:目标岗位标题 > 偏好类别名 > 未填写提示(load 时一次算好)。 */
    private String resolveIntent(Job job, CareerPreference preference) {
        if (job != null) {
            return job.title();
        }
        if (preference != null && preference.preferredCategoryId() != null) {
            return jobCategoryDao.findById(preference.preferredCategoryId())
                    .map(category -> category.name())
                    .orElse("未填写(可在「求职偏好」补充)");
        }
        return "未填写(可在「求职偏好」补充)";
    }

    /** 基本信息(只收非空字段)。 */
    private static List<String> basicInfoLines(ResumeData data) {
        Student student = data.student();
        List<String> lines = new java.util.ArrayList<>();
        if (notBlank(data.majorName())) {
            lines.add("专业:" + data.majorName());
        }
        if (notBlank(student.grade())) {
            lines.add("年级:" + student.grade());
        }
        if (student.educationLevel() != null) {
            lines.add("学历:" + student.educationLevel().label());
        }
        if (student.graduationYear() != null) {
            lines.add("毕业年份:" + student.graduationYear());
        }
        if (notBlank(student.bio())) {
            lines.add("个人简介:" + student.bio());
        }
        return lines;
    }

    /** 项目正文行:技术栈一行 + 描述逐行(无内容则空列表)。 */
    private static List<String> projectDescriptionLines(Project project) {
        List<String> lines = new java.util.ArrayList<>();
        if (notBlank(project.techStack())) {
            lines.add("技术栈:" + project.techStack());
        }
        if (notBlank(project.url())) {
            lines.add("链接:" + project.url());
        }
        lines.addAll(descriptionLines(project.description()));
        return lines;
    }

    /** 自由文本按换行拆行,忽略空行/空白行。 */
    private static List<String> descriptionLines(String description) {
        if (description == null) {
            return List.of();
        }
        return description.lines()
                .map(String::strip)
                .filter(line -> !line.isEmpty())
                .toList();
    }

    /** 证书补充信息:分数 · 发证单位 · 取得时间(有才拼)。 */
    private static String certificateMeta(Certificate certificate) {
        return List.of(
                notBlank(certificate.score()) ? certificate.score() : "",
                notBlank(certificate.issuer()) ? certificate.issuer() : "",
                certificate.obtainedDate() == null ? ""
                        : certificate.obtainedDate().format(MONTH))
                .stream().filter(part -> !part.isEmpty())
                .collect(Collectors.joining(" · "));
    }

    /** 时间段行(起止都空则不生成)。 */
    private static String periodText(LocalDate start, LocalDate end) {
        if (start == null && end == null) {
            return null;
        }
        if (start == null) {
            return "至 " + end.format(MONTH);
        }
        if (end == null) {
            return start.format(MONTH) + " 至今";
        }
        return start.format(MONTH) + " ~ " + end.format(MONTH);
    }

    private static void appendPeriod(StringBuilder md, LocalDate start, LocalDate end) {
        String period = periodText(start, end);
        if (period != null) {
            md.append("- ").append(period).append("\n");
        }
    }

    private static void appendBullets(StringBuilder md, List<String> lines) {
        for (String line : lines) {
            md.append("- ").append(line).append("\n");
        }
    }

    private static void appendHtmlPeriod(StringBuilder html, LocalDate start, LocalDate end) {
        String period = periodText(start, end);
        if (period != null) {
            html.append("<li>").append(escapeHtml(period)).append("</li>\n");
        }
    }

    private static void appendHtmlBullets(StringBuilder html, List<String> lines) {
        for (String line : lines) {
            html.append("<li>").append(escapeHtml(line)).append("</li>\n");
        }
    }

    /** XHTML 转义(HTML 里动态文本按此处理,保证可解析)。 */
    static String escapeHtml(String text) {
        if (text == null) {
            return "";
        }
        return text.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&#34;")
                .replace("'", "&#39;");
    }

    private static boolean notBlank(String text) {
        return text != null && !text.isBlank();
    }
}