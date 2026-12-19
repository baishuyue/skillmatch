package com.dgut.skillmatch.recommendation;

import com.dgut.skillmatch.model.CareerPreference;
import com.dgut.skillmatch.model.EmploymentType;
import com.dgut.skillmatch.model.Experience;
import com.dgut.skillmatch.model.Job;
import com.dgut.skillmatch.model.JobMajor;
import com.dgut.skillmatch.model.JobSkill;
import com.dgut.skillmatch.model.Major;
import com.dgut.skillmatch.model.MatchLevel;
import com.dgut.skillmatch.model.MatchResult;
import com.dgut.skillmatch.model.Project;
import com.dgut.skillmatch.model.RemotePreference;
import com.dgut.skillmatch.model.RequirementType;
import com.dgut.skillmatch.model.WorkMode;
import com.dgut.skillmatch.util.JsonUtils;
import com.dgut.skillmatch.util.ValidationUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 匹配引擎(附录 A.2-A.9),纯函数、无 I/O:
 * 输入学生画像快照与岗位要求快照,输出单岗位匹配结果。
 *
 * <p>总分 = 技能 45 + 求职意向 20 + 背景 15 + 经历 10 + 潜力 10(满分 100),
 * 各分项四舍五入到 0.1 后求和;置信度保留 3 位小数。
 */
public final class MatchEngine {
    private MatchEngine() {
    }

    /** 主入口:对单个岗位计算匹配结果(v2.0 口径:技能名归一化、经历完整度含项目)。 */
    public static MatchResult compute(long runId, long studentId,
                                       StudentProfile p, JobRequirement r) {
        return compute(runId, studentId, p, r, false);
    }

    /**
     * v1.0 历史口径(附录 A 原实现),供离线评估对比:
     * 项目相关性按技术栈精确字符串匹配(不归一化),经历完整度只看实习。
     */
    public static MatchResult computeV1(long runId, long studentId,
                                         StudentProfile p, JobRequirement r) {
        return compute(runId, studentId, p, r, true);
    }

    /**
     * v2.1 主入口(P9 §3.2):五维口径与 v2.0 完全一致,只换技能分公式 ——
     * skillScore = 45×(0.75×必需覆盖 + 0.25×优先覆盖) − gap_penalty×(1 − 必需覆盖)。
     * gapPenalty ≤ 0 时与 v2.0 逐位一致(缺口惩罚关闭);
     * MMR 重排与反事实解释在服务层(MmrReranker / CounterfactualAnalyzer),引擎不落库。
     */
    public static MatchResult computeV21(long runId, long studentId,
                                         StudentProfile p, JobRequirement r,
                                         double gapPenalty) {
        double skill = round1(skillScoreV21(p, r, gapPenalty));
        double pref = round1(preferenceScore(p, r));
        double bg = round1(backgroundScore(p, r));
        double exp = round1(experienceScore(p, r, false));
        double pot = round1(potentialScore(p));
        double total = round1(skill + pref + bg + exp + pot);
        double conf = round3(confidence(p, false));
        MatchLevel level = MatchLevel.fromScore(total);

        List<Map<String, Object>> strengths = strengthItems(p, r);
        List<Map<String, Object>> gaps = gapItems(p, r);
        String explanation = explanation(p, r, skill, pref, bg, exp, pot, total, conf, level, false);

        return new MatchResult(runId, studentId, r.job().id(),
                dec1(total), dec1(skill), dec1(pref), dec1(bg), dec1(exp), dec1(pot),
                dec3(conf), level,
                JsonUtils.toJson(strengths), JsonUtils.toJson(gaps), explanation);
    }

    /**
     * v4 特征提取桥(P9 G1):一次性暴露各维原始分,供 {@code ltr.FeatureExtractor}
     * 归一化为 35 维特征。只读、无副作用,v2.0/v2.1/v3.0 既有公式逐位不变。
     */
    public record Components(double requiredCoverage, double preferredCoverage,
                             double category, double city, double salary,
                             double employment, double remote,
                             double major, double education, double graduation,
                             long relatedProjects, long relatedExperiences,
                             double projectQuality, double diversity, int certificates,
                             double breadth, double avgLevel,
                             double confidence, double preferenceCompleteness) {
    }

    /** v4 特征桥:返回画像×岗位的原始分(口径与 v2.0 分项完全一致)。 */
    public static Components components(StudentProfile p, JobRequirement r) {
        Job job = r.job();
        CareerPreference pref = p.preference();
        double req = weightedCoverage(p, r.requiredSkills());
        double prefCov = r.preferredSkills().isEmpty()
                ? req : weightedCoverage(p, r.preferredSkills());
        long relatedProjects = p.projects().stream()
                .filter(prj -> isRelatedProject(prj, r, false)).count();
        long relatedExperiences = p.experiences().stream()
                .filter(e -> isRelatedExperience(e, r)).count();
        double avg = p.skills().isEmpty() ? 0
                : p.skills().stream().mapToInt(s -> s.level()).average().orElse(0);
        return new Components(req, prefCov,
                categoryScore(pref, job), cityScore(pref, job), salaryScore(pref, job),
                employmentScore(pref, job), remoteScore(pref, job),
                majorScore(p, r), job.educationRequirement().educationScore(p.student().educationLevel()),
                graduationScore(p, job),
                relatedProjects, relatedExperiences, qualityScore(p), diversityScore(p),
                p.certificates().size(),
                Math.min(p.skills().size(), 10) / 10.0,
                Math.max(0.0, Math.min(1.0, (avg - 1.0) / 4.0)),
                confidence(p, false), preferenceCompleteness(p));
    }

    private static MatchResult compute(long runId, long studentId,
                                       StudentProfile p, JobRequirement r, boolean legacy) {
        double skill = round1(skillScore(p, r));
        double pref = round1(preferenceScore(p, r));
        double bg = round1(backgroundScore(p, r));
        double exp = round1(experienceScore(p, r, legacy));
        double pot = round1(potentialScore(p));
        double total = round1(skill + pref + bg + exp + pot);
        double conf = round3(confidence(p, legacy));
        MatchLevel level = MatchLevel.fromScore(total);

        List<Map<String, Object>> strengths = strengthItems(p, r);
        List<Map<String, Object>> gaps = gapItems(p, r);
        String explanation = explanation(p, r, skill, pref, bg, exp, pot, total, conf, level, legacy);

        return new MatchResult(runId, studentId, r.job().id(),
                dec1(total), dec1(skill), dec1(pref), dec1(bg), dec1(exp), dec1(pot),
                dec3(conf), level,
                JsonUtils.toJson(strengths), JsonUtils.toJson(gaps), explanation);
    }

    // ------------------------------------------------------------------
    // A.2 技能匹配(45 分)
    // ------------------------------------------------------------------

    /** coverage = 学生等级/要求等级,封顶 1.0;未掌握为 0。 */
    static double coverageOf(StudentProfile p, JobSkill js) {
        int level = p.levelOf(js.skillId());
        if (level <= 0) {
            return 0.0;
        }
        return Math.min((double) level / js.minLevel(), 1.0);
    }

    /** 按权重(1.0-3.0)加权的覆盖率;无技能时为 0。 */
    static double weightedCoverage(StudentProfile p, List<JobSkill> skills) {
        if (skills.isEmpty()) {
            return 0.0;
        }
        double weightedSum = 0.0;
        double weightSum = 0.0;
        for (JobSkill js : skills) {
            weightedSum += coverageOf(p, js) * js.weight().doubleValue();
            weightSum += js.weight().doubleValue();
        }
        return weightSum == 0.0 ? 0.0 : weightedSum / weightSum;
    }

    /** 技能分 = 45 ×(0.75×必需覆盖率 + 0.25×优先覆盖率);无优先技能时优先覆盖率取必需值。 */
    static double skillScore(StudentProfile p, JobRequirement r) {
        List<JobSkill> required = r.requiredSkills();
        List<JobSkill> preferred = r.preferredSkills();
        double reqCov = weightedCoverage(p, required);
        double prefCov = preferred.isEmpty() ? reqCov : weightedCoverage(p, preferred);
        return 45.0 * (0.75 * reqCov + 0.25 * prefCov);
    }

    // ------------------------------------------------------------------
    // v2.1 缺口惩罚(P9 §3.2):skillScore 在 v2.0 基础上减 gap_penalty×(1 − 必需覆盖)
    // ------------------------------------------------------------------

    /**
     * 缺口惩罚项 = gap_penalty ×(1 − requiredCoverage):
     * 必需技能全覆盖(requiredCoverage = 1)→ 0(不扣);
     * 必需技能全缺(requiredCoverage = 0)→ 恰好扣 gap_penalty。
     * 独立成方法以便边界测试直接实证(防公式丢负号,P9 §7)。
     */
    static double gapPenaltyTerm(double requiredCoverage, double gapPenalty) {
        return gapPenalty * (1.0 - requiredCoverage);
    }

    /**
     * v2.1 技能分 = v2.0 技能分 − 缺口惩罚项,下限 0(总分不为负);
     * gapPenalty ≤ 0(配置关闭)时与 v2.0 公式完全一致。
     */
    static double skillScoreV21(StudentProfile p, JobRequirement r, double gapPenalty) {
        if (gapPenalty <= 0.0) {
            return skillScore(p, r);
        }
        double v20 = skillScore(p, r);
        double reqCov = weightedCoverage(p, r.requiredSkills());
        return Math.max(0.0, v20 - gapPenaltyTerm(reqCov, gapPenalty));
    }

    // ------------------------------------------------------------------
    // A.3 求职意向(20 分):类别 6 + 城市 6 + 薪资 4 + 用工 2 + 办公 2
    // ------------------------------------------------------------------

    static double preferenceScore(StudentProfile p, JobRequirement r) {
        CareerPreference pref = p.preference();
        Job job = r.job();
        return categoryScore(pref, job)
                + cityScore(pref, job)
                + salaryScore(pref, job)
                + employmentScore(pref, job)
                + remoteScore(pref, job);
    }

    /** 期望类别:一致 6,未填 3,不一致 0。 */
    static double categoryScore(CareerPreference pref, Job job) {
        if (pref == null || pref.preferredCategoryId() == null) {
            return 3.0;
        }
        return pref.preferredCategoryId() == job.categoryId() ? 6.0 : 0.0;
    }

    /** 期望城市:一致(忽略大小写与首尾空格)6,未填 3,不一致 0。 */
    static double cityScore(CareerPreference pref, Job job) {
        if (pref == null || isBlank(pref.preferredCity())) {
            return 3.0;
        }
        return pref.preferredCity().trim().equalsIgnoreCase(safe(job.city())) ? 6.0 : 0.0;
    }

    /**
     * 薪资:范围重叠 4;任一侧未填 2;差距 ≤ 20%×max(岗位上限,期望上限) 2;否则 0。
     */
    static double salaryScore(CareerPreference pref, Job job) {
        Integer pMin = pref == null ? null : pref.salaryMin();
        Integer pMax = pref == null ? null : pref.salaryMax();
        Integer jMin = job.salaryMin();
        Integer jMax = job.salaryMax();
        boolean studentKnown = pMin != null && pMax != null;
        boolean jobKnown = jMin != null && jMax != null;
        if (!studentKnown || !jobKnown) {
            return 2.0;
        }
        if (pMin <= jMax && jMin <= pMax) {
            return 4.0;
        }
        double gap = pMax < jMin ? (double) jMin - pMax
                : (double) pMin - jMax;
        double threshold = 0.2 * Math.max(jMax, pMax);
        return gap <= threshold ? 2.0 : 0.0;
    }

    /** 用工类型:岗位「两者皆可」视为完全匹配 2;学生两者皆可 1;一致 2;否则 0。 */
    static double employmentScore(CareerPreference pref, Job job) {
        EmploymentType want = pref == null || pref.employmentType() == null
                ? EmploymentType.BOTH : pref.employmentType();
        EmploymentType offer = job.employmentType();
        if (offer == EmploymentType.BOTH) {
            return 2.0;
        }
        if (want == EmploymentType.BOTH) {
            return 1.0;
        }
        return want == offer ? 2.0 : 0.0;
    }

    /** 办公方式:一致 2;学生无偏好 1;岗位混合办公 1;否则 0。 */
    static double remoteScore(CareerPreference pref, Job job) {
        RemotePreference want = pref == null || pref.remotePreference() == null
                ? RemotePreference.ANY : pref.remotePreference();
        WorkMode offer = job.workMode();
        if (want == RemotePreference.ANY) {
            return 1.0;
        }
        if (want.name().equals(offer.name())) {
            return 2.0;
        }
        if (offer == WorkMode.HYBRID) {
            return 1.0;
        }
        return 0.0;
    }

    // ------------------------------------------------------------------
    // A.4 背景(15 分):专业 7 + 学历 5 + 毕业年份 3
    // ------------------------------------------------------------------

    static double backgroundScore(StudentProfile p, JobRequirement r) {
        return majorScore(p, r)
                + r.job().educationRequirement().educationScore(p.student().educationLevel())
                + graduationScore(p, r.job());
    }

    /**
     * 专业:命中必需 7,命中优先 5.5;岗位专业清单为空时基线分 3.5;
     * 与岗位要求专业同属一个大类 4;其余 0。学生未填专业计 0(空清单仍取基线分)，分数不是雇主资格判定。
     */
    static double majorScore(StudentProfile p, JobRequirement r) {
        List<JobMajor> majors = r.majors();
        if (majors.isEmpty()) {
            return 3.5;
        }
        Major studentMajor = p.major();
        if (studentMajor == null) {
            return 0.0;
        }
        for (JobMajor jm : majors) {
            if (jm.majorId() == studentMajor.id()) {
                return jm.requirementType() == RequirementType.REQUIRED ? 7.0 : 5.5;
            }
        }
        boolean sameCategory = majors.stream()
                .anyMatch(jm -> jm.majorCategory() != null
                        && jm.majorCategory().equals(studentMajor.category()));
        return sameCategory ? 4.0 : 0.0;
    }

    /** 毕业年份:任一侧未填 1.5;在岗位要求区间内(含边界)3;否则 0。 */
    static double graduationScore(StudentProfile p, Job job) {
        Integer studentYear = p.student().graduationYear();
        Integer min = job.graduationYearMin();
        Integer max = job.graduationYearMax();
        if (studentYear == null || (min == null && max == null)) {
            return 1.5;
        }
        if (min != null && studentYear < min) {
            return 0.0;
        }
        if (max != null && studentYear > max) {
            return 0.0;
        }
        return 3.0;
    }

    // ------------------------------------------------------------------
    // A.5 经历(10 分):相关项目 0/2/4 + 相关实习 4(否则任意实习 2)+ 项目质量 2
    // ------------------------------------------------------------------

    static double experienceScore(StudentProfile p, JobRequirement r, boolean legacy) {
        return relatedProjectScore(p, r, legacy) + relatedExperienceScore(p, r) + qualityScore(p);
    }

    /** 相关项目:技术栈与岗位技能名有交集即相关;0/1/≥2 段 → 0/2/4。 */
    static double relatedProjectScore(StudentProfile p, JobRequirement r, boolean legacy) {
        long n = p.projects().stream().filter(prj -> isRelatedProject(prj, r, legacy)).count();
        if (n >= 2) {
            return 4.0;
        }
        return n == 1 ? 2.0 : 0.0;
    }

    /**
     * v2.0:技术栈与岗位技能名都经 {@link SkillNormalizer#normalizeSkill} 归一化
     * (SpringBoot≡Spring Boot、Vue.js≡Vue、NodeJS≡Node.js 等)后有交集即相关;
     * v1.0(legacy):两边仅小写后精确匹配,技术栈写别名(如 vue.js)不算相关。
     */
    static boolean isRelatedProject(Project prj, JobRequirement r, boolean legacy) {
        if (legacy) {
            Set<String> jobSkillNames = r.skills().stream()
                    .map(js -> safe(js.skillName()).trim().toLowerCase())
                    .filter(s -> !s.isBlank())
                    .collect(Collectors.toSet());
            return Arrays.stream(ValidationUtils.splitTechStack(prj.techStack()))
                    .map(String::toLowerCase)
                    .anyMatch(jobSkillNames::contains);
        }
        Set<String> jobSkillNames = r.skills().stream()
                .map(js -> SkillNormalizer.normalizeSkill(js.skillName()))
                .filter(s -> !s.isBlank())
                .collect(Collectors.toSet());
        return Arrays.stream(ValidationUtils.splitTechStack(prj.techStack()))
                .map(SkillNormalizer::normalizeSkill)
                .anyMatch(jobSkillNames::contains);
    }

    /**
     * 相关实习:岗位名称含岗位类别关键词(如「后端开发」→「后端」)、
     * 描述提到必需技能、或岗位名称与岗位技能名重叠,三者其一。
     * 有相关实习 4;有任意实习 2;无实习 0。
     */
    static double relatedExperienceScore(StudentProfile p, JobRequirement r) {
        if (p.experiences().isEmpty()) {
            return 0.0;
        }
        boolean anyRelated = p.experiences().stream().anyMatch(e -> isRelatedExperience(e, r));
        return anyRelated ? 4.0 : 2.0;
    }

    static boolean isRelatedExperience(Experience e, JobRequirement r) {
        String title = safe(e.position());
        String desc = safe(e.description());
        String category = safe(r.categoryName());
        if (!category.isBlank()
                && (title.contains(category) || title.contains(categoryKeyword(category)))) {
            return true;
        }
        for (JobSkill js : r.requiredSkills()) {
            String name = safe(js.skillName());
            if (!name.isBlank() && (title.contains(name) || desc.contains(name))) {
                return true;
            }
        }
        String titleLower = title.toLowerCase();
        for (JobSkill js : r.skills()) {
            String skillLower = safe(js.skillName()).trim().toLowerCase();
            if (!skillLower.isBlank() && titleLower.contains(skillLower)) {
                return true;
            }
        }
        return false;
    }

    /** 类别关键词:去掉「开发/工程」后缀,如 后端开发→后端、算法工程→算法。 */
    static String categoryKeyword(String categoryName) {
        String name = safe(categoryName).trim();
        for (String suffix : new String[]{"开发", "工程", "经理"}) {
            if (name.length() > suffix.length() && name.endsWith(suffix)) {
                return name.substring(0, name.length() - suffix.length());
            }
        }
        return name;
    }

    /** 项目质量:完整项目(role/techStack/description 全非空)≥2 段 2,1 段 1.5,不完整 1,无项目 0。 */
    static double qualityScore(StudentProfile p) {
        if (p.projects().isEmpty()) {
            return 0.0;
        }
        long complete = p.projects().stream().filter(MatchEngine::isCompleteProject).count();
        if (complete >= 2) {
            return 2.0;
        }
        if (complete == 1) {
            return 1.5;
        }
        return 1.0;
    }

    static boolean isCompleteProject(Project prj) {
        return !isBlank(prj.role()) && !isBlank(prj.techStack()) && !isBlank(prj.description());
    }

    // ------------------------------------------------------------------
    // A.5 潜力(10 分):广度 3 + 深度 3 + 证书 2 + 多样性 2
    // ------------------------------------------------------------------

    static double potentialScore(StudentProfile p) {
        return breadthScore(p) + levelScore(p) + certificateScore(p) + diversityScore(p);
    }

    /** 广度:min(技能数,10)/10 × 3。 */
    static double breadthScore(StudentProfile p) {
        return Math.min(p.skills().size(), 10) / 10.0 * 3.0;
    }

    /** 深度:(平均等级-1)/4 × 3;0 技能时为 0。 */
    static double levelScore(StudentProfile p) {
        if (p.skills().isEmpty()) {
            return 0.0;
        }
        double avg = p.skills().stream().mapToInt(s -> s.level()).average().orElse(0);
        return (avg - 1.0) / 4.0 * 3.0;
    }

    /** 证书:0 张 0,1 张 1,≥2 张 2。 */
    static double certificateScore(StudentProfile p) {
        int n = p.certificates().size();
        if (n >= 2) {
            return 2.0;
        }
        return n == 1 ? 1.0 : 0.0;
    }

    /** 多样性:项目与实习都有 2,只有其一 1,都没有 0。 */
    static double diversityScore(StudentProfile p) {
        boolean hasProjects = !p.projects().isEmpty();
        boolean hasExperiences = !p.experiences().isEmpty();
        if (hasProjects && hasExperiences) {
            return 2.0;
        }
        if (hasProjects || hasExperiences) {
            return 1.0;
        }
        return 0.0;
    }

    // ------------------------------------------------------------------
    // A.8 置信度:0.35 技能 + 0.25 项目 + 0.20 偏好 + 0.20 实习
    // ------------------------------------------------------------------

    static double confidence(StudentProfile p, boolean legacy) {
        return 0.35 * skillCompleteness(p)
                + 0.25 * projectCompleteness(p)
                + 0.20 * preferenceCompleteness(p)
                + 0.20 * experienceCompleteness(p, legacy);
    }

    /** 画像完整度(0-1,即 A.8 置信度公式,v2.0 口径):看板/首页展示用公开包装。 */
    public static double profileCompleteness(StudentProfile p) {
        return confidence(p, false);
    }

    /** 技能完整度 = 0.6×min(数,5)/5 + 0.4×有佐证数/总数。 */
    static double skillCompleteness(StudentProfile p) {
        int count = p.skills().size();
        if (count == 0) {
            return 0.0;
        }
        long evidenced = p.skills().stream().filter(s -> !isBlank(s.evidence())).count();
        return 0.6 * Math.min(count, 5) / 5.0
                + 0.4 * evidenced / (double) count;
    }

    /** 项目完整度:0 段 0.3,1 段 0.7,≥2 段 1.0。 */
    static double projectCompleteness(StudentProfile p) {
        int n = p.projects().size();
        if (n >= 2) {
            return 1.0;
        }
        return n == 1 ? 0.7 : 0.3;
    }

    /** 偏好完整度:类别、城市、薪资上下限、用工类型、办公方式 5 项 × 0.2(带默认值的项视为已填)。 */
    static double preferenceCompleteness(StudentProfile p) {
        CareerPreference pref = p.preference();
        if (pref == null) {
            return 0.0;
        }
        double score = 0.0;
        if (pref.preferredCategoryId() != null) {
            score += 0.2;
        }
        if (!isBlank(pref.preferredCity())) {
            score += 0.2;
        }
        if (pref.salaryMin() != null && pref.salaryMax() != null) {
            score += 0.2;
        }
        score += 0.2; // employment_type,默认 BOTH 视为已选
        score += 0.2; // remote_preference,默认 ANY 视为已选
        return score;
    }

    /**
     * 经历完整度(v2.0,P0-2 修正):项目或实习至少一类 → 1.0,两者皆无 → 0.0。
     * v1.0(legacy)只看实习;有项目无实习的学生 v2.0 置信度不再被低估。
     */
    static double experienceCompleteness(StudentProfile p, boolean legacy) {
        if (legacy) {
            return p.experiences().isEmpty() ? 0.0 : 1.0;
        }
        return (p.projects().isEmpty() && p.experiences().isEmpty()) ? 0.0 : 1.0;
    }

    // ------------------------------------------------------------------
    // A.6 优势/差距(coverage ≥0.8 且等级达标 → 优势;<0.8 → 差距;各取权重加权前三)
    // ------------------------------------------------------------------

    static List<Map<String, Object>> strengthItems(StudentProfile p, JobRequirement r) {
        return r.skills().stream()
                .filter(js -> coverageOf(p, js) >= 0.8 && p.levelOf(js.skillId()) >= js.minLevel())
                .sorted(Comparator.comparingDouble(
                        (JobSkill js) -> -js.weight().doubleValue() * coverageOf(p, js)))
                .limit(3)
                .map(js -> item(p, js, true))
                .collect(Collectors.toList());
    }

    static List<Map<String, Object>> gapItems(StudentProfile p, JobRequirement r) {
        return gapItems(p, r, false);
    }

    /** v3 也展示 4/5 这种覆盖率已达 80%、但尚未达标的技能。 */
    static List<Map<String, Object>> gapItems(StudentProfile p, JobRequirement r,
                                              boolean includeNearMiss) {
        return r.skills().stream()
                .filter(js -> includeNearMiss ? p.levelOf(js.skillId()) < js.minLevel()
                        : coverageOf(p, js) < 0.8)
                .sorted(Comparator.comparingDouble(
                        (JobSkill js) -> -js.weight().doubleValue() * (1.0 - coverageOf(p, js))))
                .limit(3)
                .map(js -> item(p, js, false))
                .collect(Collectors.toList());
    }

    private static Map<String, Object> item(StudentProfile p, JobSkill js, boolean strength) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("skill", js.skillName());
        map.put("level", p.levelOf(js.skillId()));
        map.put("requiredLevel", js.minLevel());
        map.put("weight", js.weight());
        map.put("coverage", pct(coverageOf(p, js)));
        if (!strength) {
            map.put("gap", js.minLevel() - p.levelOf(js.skillId()));
        }
        return map;
    }

    // ------------------------------------------------------------------
    // A.6 解释模板(真实数值填充)
    // ------------------------------------------------------------------

    static String explanation(StudentProfile p, JobRequirement r,
                               double skill, double pref, double bg, double exp,
                               double pot, double total, double conf, MatchLevel level,
                               boolean legacy) {
        long projects = p.projects().stream().filter(prj -> isRelatedProject(prj, r, legacy)).count();
        return JsonUtils.toJson(explanationFields(p, r, skill, pref, bg, exp, pot, total, conf, level,
                new ExperienceEvidence(projects, relatedExperiences(p, r)), gapItems(p, r)));
    }

    /** 经验分与展示使用同一组已解析证据，避免图谱识别了别名而文字仍称无关联。 */
    record ExperienceEvidence(long projects, List<String> internships) {
        double score(StudentProfile profile) {
            double projectPoints = Math.min(projects, 2) * 2.0;
            double internshipPoints = !internships.isEmpty() ? 4.0
                    : profile.experiences().isEmpty() ? 0.0 : 2.0;
            return projectPoints + internshipPoints + qualityScore(profile);
        }
    }

    static Map<String, Object> explanationFields(StudentProfile p, JobRequirement r,
                                                  double skill, double pref, double bg, double exp,
                                                  double pot, double total, double conf, MatchLevel level,
                                                  ExperienceEvidence evidence,
                                                  List<Map<String, Object>> gaps) {
        List<Map<String, Object>> strengths = strengthItems(p, r);
        double reqCov = weightedCoverage(p, r.requiredSkills());
        double prefCov = r.preferredSkills().isEmpty()
                ? reqCov : weightedCoverage(p, r.preferredSkills());

        Map<String, Object> explanation = new LinkedHashMap<>();
        explanation.put("summary", "总分 " + MatchLevel.formatScore(total) + "(" + level.label()
                + "):技能 " + MatchLevel.formatScore(skill) + "/45、求职意向 "
                + MatchLevel.formatScore(pref) + "/20、背景 " + MatchLevel.formatScore(bg)
                + "/15、经历 " + MatchLevel.formatScore(exp) + "/10、潜力 "
                + MatchLevel.formatScore(pot) + "/10");
        explanation.put("skill", "必需技能覆盖率 " + pct(reqCov)
                + ",优先技能覆盖率 " + pct(prefCov)
                + (strengths.isEmpty() ? "" : "。优势:" + joinSkills(strengths, true))
                + (gaps.isEmpty() ? "" : (strengths.isEmpty() ? "" : "、") + "差距:"
                + joinSkills(gaps, false)));
        explanation.put("preference", preferenceExplanation(p, r));
        explanation.put("background", backgroundExplanation(p, r));
        explanation.put("experience", experienceExplanation(p, evidence));
        explanation.put("potential", potentialExplanation(p));
        explanation.put("confidence", "画像完整度 " + String.format(Locale.ROOT, "%.3f", conf));
        List<String> related = evidence.internships();
        if (!related.isEmpty()) {
            explanation.put("relatedExperience", String.join("、", related));
        }
        return explanation;
    }

    private static String joinSkills(List<Map<String, Object>> items, boolean strength) {
        return items.stream()
                .map(m -> m.get("skill") + "("
                        + (strength
                        ? "现 " + m.get("level") + "/需 " + m.get("requiredLevel") + ")"
                        : "需 " + m.get("requiredLevel") + ",现 " + m.get("level") + ")"))
                .collect(Collectors.joining("、"));
    }

    private static String preferenceExplanation(StudentProfile p, JobRequirement r) {
        CareerPreference pref = p.preference();
        Job job = r.job();
        List<String> parts = new ArrayList<>();
        if (pref == null) {
            return "未填写求职偏好。";
        }
        parts.add(pref.preferredCategoryId() != null && pref.preferredCategoryId() == job.categoryId()
                ? "期望类别一致" : "期望类别不一致或未填");
        parts.add(!isBlank(pref.preferredCity())
                ? ("期望城市" + (cityScore(pref, job) >= 6.0 ? "一致" : "不一致")
                + "(" + pref.preferredCity().trim() + ")") : "期望城市未填");
        double salary = salaryScore(pref, job);
        parts.add(salary >= 4.0 ? "薪资范围重叠" : salary >= 2.0 ? "薪资接近或未填" : "薪资差距较大");
        double employment = employmentScore(pref, job);
        parts.add(employment >= 2.0 ? "用工类型匹配" : employment >= 1.0 ? "用工类型部分匹配" : "用工类型不匹配");
        double remote = remoteScore(pref, job);
        parts.add(remote >= 2.0 ? "办公方式一致" : remote >= 1.0 ? "办公方式可协商" : "办公方式不一致");
        return String.join(",", parts) + "。";
    }

    /** Explain recorded conditions, not the number awarded by the legacy major score. */
    private static String majorExplanation(StudentProfile p, List<JobMajor> majors) {
        if (majors.isEmpty()) return "岗位记录未列明专业要求，请核对招聘公告";
        Long id = p.student().majorId();
        var required = majors.stream().filter(m -> m.requirementType() == RequirementType.REQUIRED).toList();
        if (id == null) {
            return required.isEmpty() ? "档案专业未填，不能核对优先项；岗位未列必需专业"
                    : "档案专业未填，不能核对必需专业";
        }
        if (required.stream().anyMatch(m -> id == m.majorId())) return "所学专业命中所列必需专业";
        boolean preferred = majors.stream().anyMatch(m -> m.requirementType() == RequirementType.PREFERRED && id == m.majorId());
        if (required.isEmpty()) return (preferred ? "命中优先项" : "未命中所列优先项") + "；岗位未列必需专业";
        var major = p.major();
        boolean related = major != null && major.id() == id && major.category() != null && !major.category().isBlank()
                && required.stream().anyMatch(m -> major.category().equals(m.majorCategory()));
        return (preferred ? "命中优先项；" : "") + "未直接命中所列必需专业"
                + (related ? "，仅与所列必需专业同属一类" : "") + "，请核对招聘公告";
    }

    private static String backgroundExplanation(StudentProfile p, JobRequirement r) {
        List<String> parts = new ArrayList<>();
        parts.add(majorExplanation(p, r.majors()));
        double edu = r.job().educationRequirement().educationScore(p.student().educationLevel());
        parts.add(edu >= 5.0 ? "学历达标" : edu >= 2.5 ? "岗位不限学历" : "学历未达岗位要求");
        double grad = graduationScore(p, r.job());
        parts.add(grad >= 3.0 ? "毕业年份在岗位要求范围内"
                : grad >= 1.5 ? "毕业年份未填或岗位无要求" : "毕业年份不在岗位要求范围内");
        if (p.major() != null && p.student().majorId() != null && p.major().id() == p.student().majorId()) {
            parts.add("所学专业:" + p.major().name());
        }
        return String.join(",", parts) + "。";
    }

    private static String experienceExplanation(StudentProfile p, ExperienceEvidence evidence) {
        if (p.projects().isEmpty() && p.experiences().isEmpty()) {
            return "暂无项目与实习经历,建议从课程实践和小型项目开始积累。";
        }
        List<String> parts = new ArrayList<>();
        long relatedProjects = evidence.projects();
        parts.add(p.projects().isEmpty() ? "暂无项目经历"
                : relatedProjects + " 段相关项目/" + p.projects().size() + " 段项目");
        List<String> relatedExp = evidence.internships();
        if (p.experiences().isEmpty()) {
            parts.add("暂无实习经历");
        } else if (relatedExp.isEmpty()) {
            parts.add("有 " + p.experiences().size() + " 段实习(与岗位无直接关联)");
        } else {
            parts.add(relatedExp.size() + " 段相关实习:" + String.join("、", relatedExp));
        }
        long complete = p.projects().stream().filter(MatchEngine::isCompleteProject).count();
        parts.add("完整项目(role/技术栈/描述齐全)" + complete + " 段");
        return String.join(",", parts) + "。";
    }

    private static String potentialExplanation(StudentProfile p) {
        return "技能广度 " + p.skills().size() + " 项"
                + (p.skills().isEmpty() ? "" : ",平均掌握等级 "
                + String.format(Locale.ROOT, "%.1f",
                p.skills().stream().mapToInt(s -> s.level()).average().orElse(0)))
                + ",证书 " + p.certificates().size() + " 张。";
    }

    private static List<String> relatedExperiences(StudentProfile p, JobRequirement r) {
        return p.experiences().stream()
                .filter(e -> isRelatedExperience(e, r))
                .map(e -> safe(e.company()) + " " + safe(e.position()))
                .collect(Collectors.toList());
    }

    // ------------------------------------------------------------------
    // 数值工具
    // ------------------------------------------------------------------

    static double round1(double value) {
        return BigDecimal.valueOf(value).setScale(1, RoundingMode.HALF_UP).doubleValue();
    }

    static double round3(double value) {
        return BigDecimal.valueOf(value).setScale(3, RoundingMode.HALF_UP).doubleValue();
    }

    static BigDecimal dec1(double value) {
        return BigDecimal.valueOf(value).setScale(1, RoundingMode.HALF_UP);
    }

    static BigDecimal dec3(double value) {
        return BigDecimal.valueOf(value).setScale(3, RoundingMode.HALF_UP);
    }

    /** 覆盖率百分比文本,保留 1 位小数。 */
    static String pct(double coverage) {
        return String.format(Locale.ROOT, "%.1f", coverage * 100) + "%";
    }

    static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

    static String safe(String value) {
        return value == null ? "" : value.trim();
    }
}