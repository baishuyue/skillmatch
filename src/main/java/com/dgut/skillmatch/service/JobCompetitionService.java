package com.dgut.skillmatch.service;

import com.dgut.skillmatch.competition.CompetitivenessCalculator;
import com.dgut.skillmatch.competition.CoverageMetric;
import com.dgut.skillmatch.competition.JobCompetitionCalculator;
import com.dgut.skillmatch.competition.JobCompetitionCalculator.CoverageAggregates;
import com.dgut.skillmatch.competition.JobCompetitionCalculator.IndexParts;
import com.dgut.skillmatch.competition.PeerPool;
import com.dgut.skillmatch.exception.ValidationException;
import com.dgut.skillmatch.model.Job;
import com.dgut.skillmatch.model.JobSkill;
import com.dgut.skillmatch.model.JobSummary;
import com.dgut.skillmatch.model.RequirementType;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.model.Student;
import com.dgut.skillmatch.model.StudentSkill;
import com.dgut.skillmatch.repository.JobCategoryDao;
import com.dgut.skillmatch.repository.JobDao;
import com.dgut.skillmatch.repository.JobSkillDao;
import com.dgut.skillmatch.repository.MajorDao;
import com.dgut.skillmatch.repository.StudentDao;
import com.dgut.skillmatch.repository.StudentSkillDao;
import com.dgut.skillmatch.util.ValidationUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.LongToIntFunction;

/**
 * 岗位竞争度服务(P8-D 高级功能 §4):单个岗位的模拟竞争画像。
 *
 * <p>候选人池(§4.2):4 名演示学生(真实画像,必需覆盖走 CoverageMetric,
 * 与推荐引擎同口径——张三对 J01 = 8/8.5)+ 120 名固定种子合成同伴
 * (PeerPool 原始覆盖值);全部只做聚合统计,不展示候选人个人姓名。
 * 指数五元组(§4.3):匹配率(覆盖 ≥ 0.6)/平均覆盖/最高覆盖/
 * 技能稀缺度(1 - 平均掌握比例)/薪资吸引力(同类 PUBLISHED 岗位
 * 薪资中位数,截断 [0,1.5] 后归一),权重 30/25/20/15/10。
 *
 * <p>权限(§8.4):requireLogin——所有登录用户可看聚合数据,不写审计;
 * 「你的覆盖率 / 排名」(§4.4:rank = 1 + 覆盖率高于你的候选人数,同分不晋级)
 * 仅对登录学生本人计算(账号无学生档案时退化为纯聚合)。
 * 岗位需存在(不要求已发布:管理员可预览草稿岗位的竞争卡片,与详情页口径一致)。
 *
 * <p>合成同伴无逐技能等级,稀缺度统计按「权重降序前缀掌握」确定性近似:
 * 总覆盖 c 的同伴掌握累计权重占比 ≤ c 的前缀技能(从最高权重技能向下掌握),
 * 演示学生按真实等级(level &gt; 0 即掌握该技能)。
 */
public class JobCompetitionService {

    private final AccessService access;
    private final JobDao jobDao;
    private final JobSkillDao jobSkillDao;
    private final StudentDao studentDao;
    private final MajorDao majorDao;
    private final StudentSkillDao studentSkillDao;
    private final JobCategoryDao jobCategoryDao;

    public JobCompetitionService(AccessService access, JobDao jobDao,
                                  JobSkillDao jobSkillDao, StudentDao studentDao,
                                  MajorDao majorDao, StudentSkillDao studentSkillDao,
                                  JobCategoryDao jobCategoryDao) {
        this.access = access;
        this.jobDao = jobDao;
        this.jobSkillDao = jobSkillDao;
        this.studentDao = studentDao;
        this.majorDao = majorDao;
        this.studentSkillDao = studentSkillDao;
        this.jobCategoryDao = jobCategoryDao;
    }

    /**
     * 竞争分析结果(§4.1 卡片字段):全部为模拟口径聚合;
     * yourCoverage/yourRank 仅登录学生本人非空(无档案账号为 null);
     * requiredCount 是岗位列明的必需项数；unratedRequiredCount 是其中无本人自评记录的项数。
     * 计算沿用原口径，竞争页在必需项为空或个人必需自评不全时不展示个人数值。
     * 岗位类别与上下限来自本次分析读取的同一岗位记录；不完整或无效的区间没有中点。
     * categorySampleSize 只数已读取且薪资区间有效完整的同类记录；样本数为 0 时没有中位数。
     * insufficient = 候选人 &lt; 10(仅供参考)。
     */
    public record CompetitionResult(double competitionIndex, String level,
                                      int candidateCount, int matchedCount,
                                      double matchRate, double avgCoverage,
                                      double topCoverage, Double yourCoverage,
                                      Integer yourRank, int rankTotal,
                                      List<String> hotSkills, double skillRarity,
                                      double salaryAttractiveness,
                                      Integer jobSalaryMidpoint,
                                      long categoryMedianSalary,
                                      int categorySampleSize,
                                      List<String> suggestions, boolean insufficient,
                                      int requiredCount, int unratedRequiredCount,
                                      long categoryId, Integer jobSalaryMin, Integer jobSalaryMax) {
        /** 分开读取的详情与分析值不一致时，不应把不同快照拼作同一份薪资证据。 */
        public boolean usesSameSalaryBasisAs(Job job) {
            return categoryId == job.categoryId()
                    && Objects.equals(jobSalaryMin, job.salaryMin())
                    && Objects.equals(jobSalaryMax, job.salaryMax());
        }
    }

    /** 岗位竞争分析入口(§4.6:所有登录用户可看聚合;不写审计)。 */
    public CompetitionResult analyze(Session session, long jobId) {
        access.requireLogin(session);
        Job job = jobDao.findById(jobId)
                .orElseThrow(() -> new ValidationException("岗位不存在"));
        List<JobSkill> required = jobSkillDao.listByJob(jobId).stream()
                .filter(js -> js.importance() == RequirementType.REQUIRED)
                .toList();
        List<JobSkill> preferred = jobSkillDao.listByJob(jobId).stream()
                .filter(js -> js.importance() == RequirementType.PREFERRED)
                .toList();

        // ---- 候选人池:演示学生(真实口径,排除本人)+ 合成同伴(原始覆盖) ----
        Long subjectId = null;
        if (session.role() == Role.STUDENT) {
            subjectId = studentDao.findByUserId(session.userId())
                    .map(Student::id).orElse(null);
        }
        List<Candidate> pool = new ArrayList<>();
        for (Student demo : demoStudents()) {
            if (subjectId != null && demo.id() == subjectId) {
                continue;
            }
            Map<Long, Integer> levels = levelsOf(demo.id());
            pool.add(new DemoCandidate(CoverageMetric.requiredCoverage(
                    required, levelOf(levels)), levels));
        }
        for (PeerPool.Peer peer : PeerPool.syntheticPeers(
                majorDao.list(), jobCategoryDao.list())) {
            pool.add(new SyntheticCandidate(
                    required.isEmpty() ? 0.0 : peer.targetJobCoverage()));
        }

        // ---- 聚合:匹配率 / 平均覆盖 / 最高覆盖 + 技能稀缺度 ----
        List<Double> coverages = pool.stream().map(Candidate::coverage).toList();
        CoverageAggregates aggregates = JobCompetitionCalculator.aggregates(coverages);
        List<JobSkill> requiredByWeight = byWeightDesc(required);
        double skillRarity = JobCompetitionCalculator.skillRarity(
                masteryFractions(requiredByWeight, pool));

        // ---- 薪资吸引力:同类 PUBLISHED 岗位薪资中位数,截断 [0,1.5] 归一 ----
        List<Double> categoryMidpoints = categorySalaryMidpoints(job);
        long categoryMedian = categoryMidpoints.isEmpty() ? 0L
                : Math.round(CompetitivenessCalculator.median(categoryMidpoints));
        Integer jobMidpoint = salaryMidpoint(job);
        double salaryAttractiveness = JobCompetitionCalculator.salaryAttractiveness(
                jobMidpoint == null ? 0L : jobMidpoint, categoryMedian);

        // ---- 指数与等级(§4.3)----
        double index = JobCompetitionCalculator.index(new IndexParts(
                aggregates.matchRate(), aggregates.avgCoverage(),
                aggregates.topCoverage(), skillRarity, salaryAttractiveness));
        String level = JobCompetitionCalculator.levelOf(index);

        // ---- 你的覆盖率与排名(§4.4:仅登录学生本人)----
        Double yourCoverage = null;
        Integer yourRank = null;
        int rankTotal = pool.size();
        Map<Long, Integer> subjectLevels = subjectId == null ? null : levelsOf(subjectId);
        if (subjectLevels != null) {
            yourCoverage = CoverageMetric.requiredCoverage(required,
                    levelOf(subjectLevels));
            yourRank = JobCompetitionCalculator.rankOf(yourCoverage, coverages);
            rankTotal = pool.size() + 1;
        }

        // ---- 热门技能:权重降序前 4 必需技能(岗位核心技能)----
        List<String> hotSkills = requiredByWeight.stream()
                .limit(4).map(JobSkill::skillName).toList();

        int unratedRequired = subjectLevels == null ? required.size()
                : (int) required.stream().filter(js -> !subjectLevels.containsKey(js.skillId())).count();
        List<String> suggestions = suggestions(subjectLevels, requiredByWeight, byWeightDesc(preferred),
                hotSkills);
        boolean insufficient = pool.size() < JobCompetitionCalculator.MIN_CANDIDATES;
        return new CompetitionResult(index, level, pool.size(),
                aggregates.matchedCount(), aggregates.matchRate(),
                aggregates.avgCoverage(), aggregates.topCoverage(),
                yourCoverage, yourRank, rankTotal, hotSkills, skillRarity,
                salaryAttractiveness, jobMidpoint, categoryMedian,
                categoryMidpoints.size(), suggestions, insufficient, required.size(), unratedRequired,
                job.categoryId(), job.salaryMin(), job.salaryMax());
    }

    // ------------------------------------------------------------ 候选人池

    /** 候选人:必需覆盖率 + 逐技能掌握判定。 */
    private interface Candidate {
        double coverage();

        boolean masters(long skillId, double cumulativeShare);
    }

    /** 演示学生候选人:真实等级快照(level > 0 即掌握该技能)。 */
    private record DemoCandidate(double coverage, Map<Long, Integer> levels)
            implements Candidate {
        @Override
        public boolean masters(long skillId, double cumulativeShare) {
            return levels.getOrDefault(skillId, 0) > 0;
        }
    }

    /**
     * 合成同伴候选人:无逐技能等级,按「权重降序前缀掌握」确定性近似——
     * 总覆盖 c 的同伴掌握累计权重占比 ≤ c 的前缀技能(从最高权重技能向下
     * 掌握,掌握量与其总覆盖自洽);只用于稀缺度聚合统计,不展示个人。
     */
    private record SyntheticCandidate(double coverage) implements Candidate {
        @Override
        public boolean masters(long skillId, double cumulativeShare) {
            return coverage >= cumulativeShare;
        }
    }

    /** 各必需技能被候选人掌握的比例(演示=真实等级,合成=前缀近似)。 */
    private static List<Double> masteryFractions(List<JobSkill> requiredByWeight,
                                                 List<Candidate> pool) {
        if (requiredByWeight.isEmpty() || pool.isEmpty()) {
            return List.of();
        }
        double totalWeight = requiredByWeight.stream()
                .mapToDouble(js -> js.weight().doubleValue()).sum();
        List<Double> fractions = new ArrayList<>(requiredByWeight.size());
        double cumulative = 0.0;
        for (JobSkill js : requiredByWeight) {
            cumulative += js.weight().doubleValue();
            double cumulativeShare = totalWeight > 0 ? cumulative / totalWeight : 1.0;
            long mastered = pool.stream()
                    .filter(c -> c.masters(js.skillId(), cumulativeShare)).count();
            fractions.add((double) mastered / pool.size());
        }
        return fractions;
    }

    /** 权重降序(同权重按技能 id 升序,保证确定性);热门技能与建议排序共用。 */
    private static List<JobSkill> byWeightDesc(List<JobSkill> skills) {
        return skills.stream()
                .sorted((a, b) -> {
                    int cmp = b.weight().compareTo(a.weight());
                    return cmp != 0 ? cmp : Long.compare(a.skillId(), b.skillId());
                })
                .toList();
    }

    // ------------------------------------------------------------ 建议(§4.1)

    /** 建议:封顶 3 条、全为正向措辞;登录学生联动画像,非学生给岗位级建议。 */
    private static List<String> suggestions(Map<Long, Integer> subjectLevels,
                                             List<JobSkill> requiredByWeight,
                                             List<JobSkill> preferredByWeight,
                                             List<String> hotSkills) {
        List<String> result = new ArrayList<>();
        boolean missingRequired = requiredByWeight.isEmpty();
        if (missingRequired) {
            String known = preferredByWeight.isEmpty()
                    ? "当前岗位记录未列明技能要求。"
                    : "当前记录仅列优先技能，不能视为必需项。";
            result.add(known + "可先看岗位描述和职责，并向招聘发布方核对。"
                    + "模拟覆盖率不能用来判断是否符合岗位条件。");
        }
        if (subjectLevels == null) {
            if (!missingRequired) {
                result.add("当前岗位记录将「" + String.join("、", hotSkills) + "」列为必需技能。");
                result.add("可用项目或练习说明你如何使用「" + hotSkills.getFirst()
                        + "」：写清你做了什么，以及怎样验证结果。");
            }
            return result;
        }
        // 未填写不是零分。说明与排名使用同一份自评，避免重复读取后口径不一致。
        List<JobSkill> unrated = requiredByWeight.stream()
                .filter(js -> !subjectLevels.containsKey(js.skillId())).toList();
        if (!unrated.isEmpty()) {
            result.add("必需技能「" + firstNames(unrated)
                    + "」尚未自评。可在技能画像补充；未填不代表不会。");
        }
        for (JobSkill js : requiredByWeight) {
            Integer level = subjectLevels.get(js.skillId());
            if (level != null && level < js.minLevel() && result.size() < 2) {
                result.add("已填自评中，「" + js.skillName() + "」低于该岗位要求：当前 "
                        + level + " 级，要求 " + js.minLevel() + " 级。");
            }
        }
        List<JobSkill> preferredGaps = preferredByWeight.stream()
                .filter(js -> subjectLevels.containsKey(js.skillId())
                        && subjectLevels.get(js.skillId()) < js.minLevel()).toList();
        List<JobSkill> preferredUnknown = preferredByWeight.stream()
                .filter(js -> !subjectLevels.containsKey(js.skillId())).toList();
        if (!preferredGaps.isEmpty() && result.size() < 3) {
            result.add("优先技能「" + firstNames(preferredGaps)
                    + "」的已填自评低于岗位参考要求，属于加分项，不是必需项。");
        }
        if (!preferredUnknown.isEmpty() && result.size() < 3) {
            result.add("优先技能「" + firstNames(preferredUnknown)
                    + "」尚未自评，可按需补充，不影响必需项判断。");
        }
        if (result.isEmpty()) {
            result.add("按已填自评，所有已列必需技能均达到参考要求；可准备项目作品用于说明。");
        }
        return result;
    }

    private static String firstNames(List<JobSkill> skills) {
        String names = String.join("、", skills.stream().limit(2).map(JobSkill::skillName).toList());
        return skills.size() <= 2 ? names : names + "等";
    }

    // ------------------------------------------------------------ 数据访问

    /** 同类(同岗位类别)PUBLISHED 岗位的薪资中位数样本((最低+最高)/2)。 */
    private List<Double> categorySalaryMidpoints(Job job) {
        List<JobSummary> sameCategory = jobDao.searchPublished(new JobDao.JobSearch(
                null, job.categoryId(), null, null, null,
                "published_at", "DESC", 1, 200));
        return sameCategory.stream()
                .map(j -> validMidpoint(j.salaryMin(), j.salaryMax()))
                .filter(Objects::nonNull)
                .toList();
    }

    /** 岗位月薪区间中点四舍五入；同类样本保留精度，只在最终中位数时取整。 */
    private static Integer salaryMidpoint(Job job) {
        Double midpoint = validMidpoint(job.salaryMin(), job.salaryMax());
        return midpoint == null ? null : (int) Math.round(midpoint);
    }

    private static Double validMidpoint(Integer min, Integer max) {
        if (min == null || max == null || !ValidationUtils.isValidSalaryRange(min, max)) {
            return null;
        }
        return (min + max) / 2.0;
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

    /** 学生技能等级快照(skillId → level)。 */
    private Map<Long, Integer> levelsOf(long studentId) {
        Map<Long, Integer> levels = new HashMap<>();
        for (StudentSkill skill : studentSkillDao.listByStudent(studentId)) {
            levels.put(skill.skillId(), skill.level());
        }
        return levels;
    }

    private static LongToIntFunction levelOf(Map<Long, Integer> levels) {
        return skillId -> levels.getOrDefault(skillId, 0);
    }
}