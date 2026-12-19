package com.dgut.skillmatch.service;

import com.dgut.skillmatch.competition.CompetitivenessCalculator;
import com.dgut.skillmatch.competition.CoverageMetric;
import com.dgut.skillmatch.competition.PeerPool;
import com.dgut.skillmatch.competition.PercentileCalculator;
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
import com.dgut.skillmatch.repository.StudentDao;
import com.dgut.skillmatch.repository.StudentSkillDao;
import com.dgut.skillmatch.util.JsonUtils;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 竞争力分析服务(P8-D 高级功能 §3):
 * 本人六维(0.35 目标岗位覆盖/0.20 技能等级/0.15 项目质量/0.15 实习/
 * 0.10 证书/0.05 偏好匹配)× 模拟同伴池(4 名演示学生 + 120 名固定种子合成同伴)
 * → 综合分 + 百分位(count(peer&lt;me)/(N-1)×100,N&lt;10 样本不足)+
 * 优势/差距(与同伴中位数比)+ 3 条「提升空间」式建议(与目标岗位差距联动)。
 *
 * <p>权限(§3.6):学生本人/已授权老师(READ)/管理员;非学生访问写
 * COMPETITIVENESS_ACCESS 审计(detail.action=ANALYZE)。
 * 目标岗位覆盖用 CoverageMetric(与 MatchEngine.weightedCoverage 同口径),
 * 偏好匹配 = MatchEngine.compute 纯计算的 preferenceScore/20,不落库、
 * 不改推荐主算法。只使用聚合统计,不展示同伴个人姓名。
 */
public class CompetitivenessService {

    /** 雷达六维标签(顺序与 Dims.values() 一致)。 */
    public static final List<String> DIMENSION_LABELS = List.of(
            "目标岗位覆盖", "技能等级", "项目质量", "实习", "证书", "偏好匹配");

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
    private final AuditLogDao auditLogDao;

    public CompetitivenessService(AccessService access, TransactionManager tx,
                                   StudentDao studentDao, MajorDao majorDao,
                                   StudentSkillDao studentSkillDao, ProjectDao projectDao,
                                   ExperienceDao experienceDao, CertificateDao certificateDao,
                                   CareerPreferenceDao careerPreferenceDao, JobDao jobDao,
                                   JobSkillDao jobSkillDao, JobMajorDao jobMajorDao,
                                   JobCategoryDao jobCategoryDao, AuditLogDao auditLogDao) {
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
        this.auditLogDao = auditLogDao;
    }

    /** 同伴筛选:专业/方向(岗位类别)/年级,null 表示不限。 */
    public record PeerFilter(Long majorId, Long directionId, String grade) {
    }

    /** 对外不把小样本百分位当作 0% 或有效估计；保留含本人的样本数。 */
    public record CohortPercentile(Double value, int sampleSize) {
        private static CohortPercentile from(PercentileCalculator.Percentile raw) {
            return new CohortPercentile(raw.insufficient() ? null : raw.value(), raw.sampleSize());
        }
        public boolean insufficient() { return value == null; }
    }

    /** 分析结果:综合分(0-100)+ 百分位 + 六维 + 优势/差距/建议 + 样本量。 */
    public record CompetitivenessResult(double score,
                                         CohortPercentile percentile,
                                         List<Double> dimensionValues,
                                         List<String> dimensionLabels,
                                         List<String> advantages, List<String> gaps,
                                         List<String> suggestions,
                                         int demoPeerCount, int syntheticPeerCount,
                                         String jobTitle) {
    }

    /** 竞争分析入口:本人/老师(已授权)/管理员;老师与管理员访问写审计。 */
    public CompetitivenessResult analyze(Session session, long studentId,
                                         long targetJobId, PeerFilter filter) {
        access.checkStudentAccess(session, studentId, AccessLevel.READ);
        if (session.role() != Role.STUDENT) {
            tx.inTransaction(conn -> {
                Map<String, Object> detail = new LinkedHashMap<>();
                detail.put("operator", session.username());
                detail.put("operatorRole", session.role().name());
                detail.put("studentId", studentId);
                detail.put("action", "ANALYZE");
                detail.put("targetJobId", targetJobId);
                auditLogDao.insert(conn, session.userId(), "COMPETITIVENESS_ACCESS",
                        "student", studentId, JsonUtils.toJson(detail));
                return null;
            });
        }

        studentDao.findById(studentId)
                .orElseThrow(() -> new ValidationException("学生档案不存在"));
        Job job = jobDao.findById(targetJobId)
                .orElseThrow(() -> new ValidationException("目标岗位不存在"));
        if (job.status() != JobStatus.PUBLISHED) {
            throw new ValidationException("目标岗位不存在或未发布");
        }

        StudentProfile profile = loadProfile(studentId);
        JobRequirement requirement = buildRequirement(job);
        CompetitivenessCalculator.Dims mine = realDims(profile, requirement);
        double myScore = CompetitivenessCalculator.score(mine);

        // ---- 同伴池:演示学生(不含本人)+ 固定种子合成同伴 ----
        List<PeerScore> peers = new ArrayList<>();
        for (Student demo : demoStudents()) {
            if (demo.id() == studentId) {
                continue;
            }
            StudentProfile demoProfile = loadProfile(demo.id());
            peers.add(peerScore("演示学生", demo.majorId(),
                    directionOf(demoProfile), demo.grade(),
                    realDims(demoProfile, requirement)));
        }
        for (PeerPool.Peer peer : PeerPool.syntheticPeers(
                majorDao.list(), jobCategoryDao.list())) {
            CompetitivenessCalculator.Dims dims = CompetitivenessCalculator.normalize(
                    peer.targetJobCoverage(), peer.skillLevel(), peer.completeProjects(),
                    peer.internship(), peer.certificates(), peer.preferenceMatch());
            peers.add(peerScore("合成同伴", peer.majorId(), peer.directionId(),
                    peer.grade(), dims));
        }
        List<PeerScore> filtered = peers.stream()
                .filter(p -> matches(p, filter))
                .collect(Collectors.toList());
        List<Double> peerScores = filtered.stream().map(PeerScore::score).toList();
        CohortPercentile percentile = CohortPercentile.from(
                PercentileCalculator.percentile(myScore, peerScores));
        int demoCount = (int) filtered.stream().filter(p -> p.kind().equals("演示学生")).count();
        int syntheticCount = filtered.size() - demoCount;
        double score100 = Math.round(myScore * 1000.0) / 10.0;
        if (percentile.insufficient()) {
            List<String> advice = new ArrayList<>();
            appendRequiredSkillAdvice(advice, requirement, profile);
            if (advice.isEmpty()) {
                advice.add(requirement.requiredSkills().isEmpty()
                        ? "该岗位记录未列明必需技能，可先查看职责或向发布方核对。"
                        : "按已填自评，该岗位列出的必需技能均达到参考等级。可用作品说明实际运用情况。");
            }
            return new CompetitivenessResult(score100, percentile, mine.values(), DIMENSION_LABELS,
                    List.of(), List.of(), List.copyOf(advice), demoCount, syntheticCount, job.title());
        }

        // ---- 优势/差距:与同伴各维中位数比较 ----
        List<List<Double>> peerDimValues = new ArrayList<>();
        for (int i = 0; i < DIMENSION_LABELS.size(); i++) {
            int dim = i;
            peerDimValues.add(filtered.stream()
                    .map(p -> p.dims().values().get(dim)).toList());
        }
        List<Double> myValues = mine.values();
        List<Double> medians = peerDimValues.stream()
                .map(CompetitivenessCalculator::median).toList();
        List<AdvantageLine> advantages = new ArrayList<>();
        List<String> gaps = new ArrayList<>();
        for (int i = 0; i < DIMENSION_LABELS.size(); i++) {
            final int dim = i;
            double mineValue = myValues.get(i);
            double median = medians.get(i);
            if (median <= 0) {
                continue;
            }
            long below = filtered.stream()
                    .filter(p -> p.dims().values().get(dim) < mineValue).count();
            long percent = Math.round(100.0 * below / filtered.size());
            String label = DIMENSION_LABELS.get(i);
            if (mineValue > median) {
                advantages.add(new AdvantageLine("「" + label + "」"
                        + String.format("%.2f", mineValue) + ":超过 " + percent
                        + "% 的模拟同伴(中位数 " + String.format("%.2f", median)
                        + ")", mineValue - median));
            } else if (mineValue < median) {
                gaps.add("「" + label + "」较同伴中位数还有提升空间(当前 "
                        + String.format("%.2f", mineValue) + ",中位数 "
                        + String.format("%.2f", median) + ")");
            }
        }
        // 优势取超出量最大的前两条(按超出量降序)。
        List<String> topAdvantages = advantages.stream()
                .sorted(Comparator.comparingDouble(AdvantageLine::excess).reversed())
                .limit(2).map(AdvantageLine::text).toList();
        List<String> suggestions = suggestions(mine, medians, requirement, profile);

        return new CompetitivenessResult(score100, percentile, myValues,
                DIMENSION_LABELS, topAdvantages, gaps, suggestions,
                demoCount, syntheticCount, job.title());
    }

    // ------------------------------------------------------------ 内部

    private record PeerScore(String kind, Long majorId, Long directionId, String grade,
                              CompetitivenessCalculator.Dims dims) {
        double score() {
            return CompetitivenessCalculator.score(dims);
        }
    }

    private static PeerScore peerScore(String kind, Long majorId, Long directionId,
                                        String grade, CompetitivenessCalculator.Dims dims) {
        return new PeerScore(kind, majorId, directionId, grade, dims);
    }

    /** 优势条目:文案 + 本人相对中位数的超出量(排序用)。 */
    private record AdvantageLine(String text, double excess) {
    }

    /** 真实学生六维(与同伴同一归一化路径)。 */
    private static CompetitivenessCalculator.Dims realDims(StudentProfile profile,
                                                            JobRequirement requirement) {
        double coverage = CoverageMetric.requiredCoverage(
                requirement.requiredSkills(), profile::levelOf);
        List<Integer> levels = profile.skills().stream()
                .map(StudentSkill::level).collect(Collectors.toList());
        double skillLevel = levels.isEmpty() ? 0.0
                : levels.stream().mapToInt(Integer::intValue).average().orElse(0) / 5.0;
        long completeProjects = profile.projects().stream()
                .filter(CompetitivenessService::isCompleteProject)
                .count();
        boolean internship = !profile.experiences().isEmpty();
        int certificates = profile.certificates().size();
        double preferenceMatch = MatchEngine.compute(0, profile.student().id(), profile,
                requirement).preferenceScore().doubleValue() / 20.0;
        return CompetitivenessCalculator.normalize(coverage, skillLevel,
                (int) completeProjects, internship, certificates, preferenceMatch);
    }

    /**
     * 完整项目口径(与匹配引擎 MatchEngine.isCompleteProject / 推荐项目质量分
     * 同口径,D-02 统一):role / techStack / description 全非空即完整。
     * 简历诊断段落的「动作+数字+结果」口径仍保留在 ResumeScorer(段落级证据用)。
     */
    private static boolean isCompleteProject(Project project) {
        return project != null && notBlank(project.role())
                && notBlank(project.techStack()) && notBlank(project.description());
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }

    /** 建议生成(§3.5):取低于中位数的维度 + 目标岗位差距联动,封顶 3 条,全为正向措辞。 */
    private static List<String> suggestions(CompetitivenessCalculator.Dims mine,
                                              List<Double> medians, JobRequirement requirement,
                                              StudentProfile profile) {
        List<String> result = new ArrayList<>();
        List<Integer> gapDims = new ArrayList<>();
        for (int i = 0; i < DIMENSION_LABELS.size(); i++) {
            if (mine.values().get(i) < medians.get(i)) {
                gapDims.add(i);
            }
        }
        gapDims.sort(Comparator.comparingDouble(
                i -> mine.values().get(i) - medians.get(i)));
        for (int dim : gapDims) {
            if (result.size() >= 3) {
                break;
            }
            result.add(suggestionFor(dim));
        }
        appendRequiredSkillAdvice(result, requirement, profile);
        if (result.isEmpty()) {
            result.add("整体竞争力:六维已达到或超过模拟同伴中位数,保持当前节奏持续打磨项目细节。");
        }
        return result;
    }

    /** 只从岗位明确列出的必需技能与本人自评给出建议，不把未填写当成不会。 */
    private static void appendRequiredSkillAdvice(List<String> result, JobRequirement req, StudentProfile profile) {
        if (result.size() >= 3) return;
        var required = req.requiredSkills();
        required.stream()
                .filter(js -> profile.skillOf(js.skillId()).map(v -> v.level() < js.minLevel()).orElse(false))
                .sorted(Comparator.comparingDouble(js -> CoverageMetric.requiredCoverage(List.of(js), profile::levelOf)))
                .limit(3 - result.size())
                .forEach(js -> result.add("目标岗位必需技能「" + js.skillName() + "」：已填自评 "
                        + profile.levelOf(js.skillId()) + " 级，岗位参考要求 " + js.minLevel()
                        + " 级。可用练习或作品检验这项差距。"));
        required.stream().filter(js -> profile.skillOf(js.skillId()).isEmpty())
                .limit(3 - result.size())
                .forEach(js -> result.add("目标岗位必需技能「" + js.skillName()
                        + "」尚未自评，暂不能判断差距。可先补充自评或作品记录。"));
    }

    /** 维度 → 正向建议文案(只说「可/能提升」,不做负向评价)。 */
    private static String suggestionFor(int dim) {
        return switch (dim) {
            case 0 -> "目标岗位覆盖:与岗位必需技能的匹配度还有提升空间,优先补齐缺口技能。";
            case 1 -> "技能等级:可把核心技能等级整体再提升一档,加深主干技术深度。";
            case 2 -> "项目质量:项目描述可补充量化数字与结果(如「响应时间从 800ms 降至 220ms」)。";
            case 3 -> "实习经历:可利用假期补一段与目标方向对口的实习,提升经历完整度。";
            case 4 -> "证书:可再考取 1 张与目标岗位相关的证书(如软考、行业认证)。";
            default -> "求职偏好:完善期望城市、薪资与用工类型可提高岗位匹配度。";
        };
    }

    private static boolean matches(PeerScore peer, PeerFilter filter) {
        if (filter == null) {
            return true;
        }
        if (filter.majorId() != null && !filter.majorId().equals(peer.majorId())) {
            return false;
        }
        if (filter.directionId() != null && !filter.directionId().equals(peer.directionId())) {
            return false;
        }
        if (filter.grade() != null && !filter.grade().equals(peer.grade())) {
            return false;
        }
        return true;
    }

    /** 真实学生的方向(岗位类别)取求职偏好,无偏好为 null(方向筛选时排除)。 */
    private static Long directionOf(StudentProfile profile) {
        CareerPreference preference = profile.preference();
        return preference == null ? null : preference.preferredCategoryId();
    }

    /** 4 名演示学生(学号 202442330101-104,DataSeeder 口径)。 */
    private List<Student> demoStudents() {
        List<String> demoNos = List.of("202442330101", "202442330102",
                "202442330103", "202442330104");
        return studentDao.listAll().stream()
                .filter(s -> demoNos.contains(s.studentNo()))
                .map(s -> studentDao.findById(s.id()).orElse(null))
                .filter(s -> s != null)
                .toList();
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
}