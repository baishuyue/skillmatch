package com.dgut.skillmatch.recommendation;

import com.dgut.skillmatch.graph.LearningPathFinder;
import com.dgut.skillmatch.graph.PersonalizedPageRank;
import com.dgut.skillmatch.graph.SkillGraph;
import com.dgut.skillmatch.model.EducationLevel;
import com.dgut.skillmatch.model.EducationRequirement;
import com.dgut.skillmatch.model.Job;
import com.dgut.skillmatch.model.JobSkill;
import com.dgut.skillmatch.model.MatchLevel;
import com.dgut.skillmatch.model.MatchResult;
import com.dgut.skillmatch.model.StudentSkill;
import com.dgut.skillmatch.util.JsonUtils;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * v3.0 图谱匹配引擎(P9 §3.3,设计 §5/§8.2):v2.0 五维口径为基底,只换技能分 ——
 * 「精确覆盖 + 图谱亲和度」混合(45×(0.7×exact + 0.3×graph) − 5×(1−必需覆盖),下限 0),
 * 再叠加硬约束软扣分(核心必需技能未掌握 −2 / 学历未达 −5 / 毕业年份区间外 −3,设计 §5.6)。
 *
 * <p>其余四维、画像完整度沿用 v2.0 分值口径。v3 将图谱词典识别的履历证据
 * 同时用于 PPR、经历分与文本解释（只提及不计入技能等级）。
 * 反事实与排序共用 {@link CounterfactualAnalyzer} / {@link MatchComparator}(v2.1 同款)。
 * 图谱不可用时的整体回退在服务层(RecommendationService,设计 §10.2):
 * 图谱未就绪 / 加载失败 / 开关关闭 → 直接走 v2.0 引擎,分数逐位一致。
 *
 * <p>纯函数、无 I/O、确定性:画像与岗位要求快照进,单岗位匹配结果出;
 * 同输入两次计算逐位一致(PPR 与 Dijkstra 均为确定性迭代)。
 */
public final class GraphMatchEngine {

    /** 个人化系数(设计 §5.2.1):α 技能等级 + β 项目技术栈使用 + γ 实习描述出现,和为 1。 */
    static final double ALPHA = 0.6;
    static final double BETA = 0.25;
    static final double GAMMA = 0.15;

    /** 必需核心技能判定线(设计 §5.6:weight ≥ 2.5 且等级 0 → 扣 2,整岗位一次)。 */
    static final double CORE_WEIGHT = 2.5;

    /** 硬约束扣分(设计 §5.6,总分软扣分,不做硬过滤)。 */
    static final double CORE_GAP_PENALTY = 2.0;
    static final double EDUCATION_PENALTY = 5.0;
    static final double GRADUATION_PENALTY = 3.0;

    private final SkillGraph graph;
    private final SkillMentionIndex mentions;
    private final double damping;
    private final int maxIterations;
    private final double tolerance;
    private final double graphWeight;
    private final Map<Long, String> resourceBySkill;
    private final Map<Long, Integer> hoursBySkill;

    /**
     * @param graph           技能图谱(调用方保证就绪;未就绪图谱由服务层回退,不进引擎)
     * @param damping         PPR 阻尼系数(默认 0.85)
     * @param maxIterations   PPR 最大迭代数(默认 50)
     * @param tolerance       PPR L1 收敛阈值(默认 1e-6)
     * @param graphWeight     图谱权重(默认 0.3;45 分内精确 0.7 + 图谱 0.3)
     * @param resourceBySkill 技能 → 学习资源标题(路径步骤用,可缺省)
     * @param hoursBySkill    技能 → 预计工时(路径代价与步骤用,可缺省,缺省 8)
     */
    public GraphMatchEngine(SkillGraph graph, double damping, int maxIterations,
                            double tolerance, double graphWeight,
                            Map<Long, String> resourceBySkill,
                            Map<Long, Integer> hoursBySkill) {
        this.graph = graph;
        this.mentions = new SkillMentionIndex(graph);
        this.damping = damping;
        this.maxIterations = maxIterations;
        this.tolerance = tolerance;
        this.graphWeight = graphWeight;
        this.resourceBySkill = Map.copyOf(resourceBySkill);
        this.hoursBySkill = Map.copyOf(hoursBySkill);
    }

    /** 对同一画像批量推荐时，只识别一次履历、求一次基础 PPR；不跨请求缓存个人数据。 */
    public Prepared prepare(StudentProfile profile) {
        return new Prepared(profile);
    }

    public final class Prepared {
        private final StudentProfile profile;
        private final ProfileEvidence evidence;
        private final Map<Long, Double> affinity;

        private Prepared(StudentProfile profile) {
            this.profile = profile;
            this.evidence = ProfileEvidence.extract(profile, mentions);
            this.affinity = affinityFor(profile, evidence);
        }

        public GraphSkillScorer.SkillBreakdown breakdown(JobRequirement requirement) {
            return GraphSkillScorer.breakdown(profile, requirement, affinity, graphWeight);
        }

        public MatchResult compute(long runId, long studentId, JobRequirement requirement) {
            MatchEngine.ExperienceEvidence related = evidence.forJob(requirement);
            Dimensions dims = dimensions(profile, requirement, related, affinity);
            double conf = MatchEngine.round3(MatchEngine.confidence(profile, false));
            MatchLevel level = MatchLevel.fromScore(dims.total());
            List<Map<String, Object>> gaps = MatchEngine.gapItems(profile, requirement, true);
            Map<String, Object> explanation = MatchEngine.explanationFields(profile, requirement,
                    dims.skill(), dims.pref(), dims.bg(), dims.exp(), dims.pot(),
                    dims.total(), conf, level, related, gaps);
            if (dims.penalty() > 0) {
                explanation.put("summary", explanation.get("summary") + "；岗位条件扣 "
                        + MatchLevel.formatScore(dims.penalty()) + " 分（总分最低 0 分）");
            }
            explanation.put("confidence", explanation.get("confidence")
                    + "。技能占 35%、项目 25%、偏好 20%、经历 20%。按模型规则计算，不是字段填写率或录用概率。");
            // 区分 v3 数值计算时的缺省处理与本人从未声明过的“零级”。
            explanation.put("skill", "必需项加权覆盖 " + coverage(requirement.requiredSkills())
                    + "；优先项加权覆盖 " + coverage(requirement.preferredSkills())
                    + (requirement.preferredSkills().isEmpty() ? "（计分沿用必需覆盖）" : "")
                    + "。自评等级除以要求等级，单项最高 100%；未填按 0 计入模型，不能据此判断不会。"
                    + "技能分还结合图谱关联与必需项缺口扣分。");
            if (profile.student().educationLevel() == null) {
                explanation.put("background", explanation.get("background").toString()
                        .replace("学历未达岗位要求", "学历未填，需核对"));
            }
            explanation.put("experience", explanation.get("experience")
                    + evidence.describe(requirement));
            explanation.put("evidenceRevision", "dictionary-1");
            return new MatchResult(runId, studentId, requirement.job().id(),
                    MatchEngine.dec1(dims.total()), MatchEngine.dec1(dims.skill()),
                    MatchEngine.dec1(dims.pref()), MatchEngine.dec1(dims.bg()),
                    MatchEngine.dec1(dims.exp()), MatchEngine.dec1(dims.pot()),
                    MatchEngine.dec3(conf), level,
                    JsonUtils.toJson(MatchEngine.strengthItems(profile, requirement)),
                    JsonUtils.toJson(gaps), JsonUtils.toJson(explanation));
        }

        private String coverage(List<JobSkill> requirements) {
            return requirements.isEmpty() ? "未列出" : MatchLevel.formatScore(
                    MatchEngine.weightedCoverage(profile, requirements) * 100) + "%";
        }

        /** 只模拟技能等级变化；涉及个人化向量的反事实仍然重算 PPR。 */
        public List<CounterfactualAnalyzer.Item> counterfactuals(JobRequirement requirement, int limit) {
            MatchEngine.ExperienceEvidence related = evidence.forJob(requirement);
            return CounterfactualAnalyzer.analyze(profile, requirement,
                    changed -> dimensions(changed, requirement, related,
                            changed == profile ? affinity : affinityFor(changed, evidence)).total(),
                    limit);
        }
    }

    /** 保留单岗位 API；服务批量打分使用 prepare。 */
    public MatchResult compute(long runId, long studentId,
                               StudentProfile profile, JobRequirement requirement) {
        return prepare(profile).compute(runId, studentId, requirement);
    }

    public GraphSkillScorer.SkillBreakdown breakdown(StudentProfile profile,
                                                     JobRequirement requirement) {
        return prepare(profile).breakdown(requirement);
    }

    public double totalScoreOf(StudentProfile profile, JobRequirement requirement) {
        Prepared prepared = prepare(profile);
        return dimensions(profile, requirement, prepared.evidence.forJob(requirement),
                prepared.affinity).total();
    }

    /** 图谱路径证据(enhance.graph.paths):每个差距技能一条 ≤3 跳最短路径(无路径/超跳数不列)。 */
    public List<Map<String, Object>> graphPaths(StudentProfile profile,
                                                 JobRequirement requirement) {
        Set<Long> sources = sources(profile);
        List<Map<String, Object>> paths = new ArrayList<>();
        Set<Long> seen = new LinkedHashSet<>();
        for (Long gap : gapIdsByPriority(profile, requirement)) {
            if (gap == null || !seen.add(gap)) {
                continue;
            }
            LearningPathFinder.Path path = LearningPathFinder.shortestPath(
                    graph, sources, gap, hoursBySkill);
            if (path.skillIds().isEmpty()
                    || path.skillIds().size() - 1 > LearningPathFinder.MAX_EVIDENCE_HOPS) {
                continue;
            }
            List<String> names = new ArrayList<>(path.skillIds().size());
            for (long id : path.skillIds()) {
                String name = graph.skillName(id);
                if (name != null) {
                    names.add(name);
                }
            }
            Map<String, Object> evidence = new LinkedHashMap<>();
            evidence.put("target", graph.skillName(gap));
            evidence.put("path", names);
            paths.add(evidence);
        }
        return paths;
    }

    /** 组合学习路径(设计 §5.9,enhance.learningPath):差距优先序最短路成步,4–6 步。 */
    public List<LearningPathFinder.Step> learningPath(StudentProfile profile,
                                                       JobRequirement requirement) {
        return LearningPathFinder.buildPath(graph, sources(profile),
                gapIdsByPriority(profile, requirement), resourceBySkill, hoursBySkill,
                strengthIdsByPriority(profile, requirement));
    }

    // ------------------------------------------------------------------
    // 个人化向量与亲和度(设计 §5.2)
    // ------------------------------------------------------------------

    /** 公开亲和度快照(v4 特征提取用;口径与内部 breakdown 完全一致)。 */
    public Map<Long, Double> affinity(StudentProfile profile) {
        return affinityOf(profile);
    }

    /** 亲和度 = PPR 结果按 max 归一(图内技能全量为键;空个人化 → 全零)。 */
    Map<Long, Double> affinityOf(StudentProfile profile) {
        return affinityFor(profile, ProfileEvidence.extract(profile, mentions));
    }

    private Map<Long, Double> affinityFor(StudentProfile profile, ProfileEvidence evidence) {
        Map<Long, Double> rank = PersonalizedPageRank.run(
                graph, personalization(profile, evidence), damping, maxIterations, tolerance);
        return PersonalizedPageRank.affinity(rank);
    }

    /**
     * 个人化向量(设计 §5.2.1):α×level(s)/5 + β×项目技术栈使用(s) + γ×实习描述出现(s),
     * 项目/实习同一技能最多记 1(不随段数累加);归一化(sum=1)在 PPR 内完成,
     * 全零(无技能/项目/实习)→ 空个人化 → PPR 全零。
     */
    Map<Long, Double> personalization(StudentProfile profile) {
        return personalization(profile, ProfileEvidence.extract(profile, mentions));
    }

    private Map<Long, Double> personalization(StudentProfile profile, ProfileEvidence evidence) {
        Map<Long, Double> raw = new LinkedHashMap<>();
        for (StudentSkill skill : profile.skills()) {
            if (graph.skillName(skill.skillId()) != null) {
                raw.merge(skill.skillId(), ALPHA * skill.level() / 5.0, Double::sum);
            }
        }
        for (long id : evidence.projectSkills()) {
            raw.merge(id, BETA, Double::sum);
        }
        for (long id : evidence.internshipSkills()) {
            raw.merge(id, GAMMA, Double::sum);
        }
        return raw;
    }

    // ------------------------------------------------------------------
    // 硬约束(设计 §5.6,总分软扣分)
    // ------------------------------------------------------------------

    /**
     * 硬约束软扣分(叠加口径,总分计算时一次性减去):
     * 必需核心技能(weight ≥ 2.5)等级 0 → −2(整岗位一次,不逐技能累加);
     * 学历未达岗位要求(岗位不限学历不计)→ −5;毕业年份在要求区间外 → −3(任一侧未填不扣)。
     */
    static double hardPenalty(StudentProfile profile, JobRequirement requirement) {
        double penalty = 0.0;
        boolean coreMissing = requirement.requiredSkills().stream().anyMatch(js ->
                js.weight().doubleValue() >= CORE_WEIGHT
                        && profile.levelOf(js.skillId()) <= 0);
        if (coreMissing) {
            penalty += CORE_GAP_PENALTY;
        }
        Job job = requirement.job();
        EducationRequirement education = job.educationRequirement();
        EducationLevel actual = profile.student().educationLevel();
        if (education != null && education != EducationRequirement.ANY
                && (actual == null || !actual.meets(education))) {
            penalty += EDUCATION_PENALTY;
        }
        Integer year = profile.student().graduationYear();
        Integer min = job.graduationYearMin();
        Integer max = job.graduationYearMax();
        if (year != null && (min != null || max != null)
                && (min != null && year < min || max != null && year > max)) {
            penalty += GRADUATION_PENALTY;
        }
        return penalty;
    }

    // ------------------------------------------------------------------
    // 路径装配输入(设计 §5.9:多源 = level ≥ 2;差距/优势各按权重加权前三)
    // ------------------------------------------------------------------

    /** 多源 Dijkstra 的源集:已掌握技能(level ≥ 2;图外技能由查找器自行跳过)。 */
    private static Set<Long> sources(StudentProfile profile) {
        Set<Long> sources = new LinkedHashSet<>();
        for (StudentSkill skill : profile.skills()) {
            if (skill.level() >= 2) {
                sources.add(skill.skillId());
            }
        }
        return sources;
    }

    /** 差距技能(当前等级低于要求)按 weight×(1−coverage) 降序取前 3(与展示差距同口径)。 */
    private static List<Long> gapIdsByPriority(StudentProfile profile,
                                                JobRequirement requirement) {
        return requirement.skills().stream()
                .filter(js -> profile.levelOf(js.skillId()) < js.minLevel())
                .sorted(Comparator.comparingDouble((JobSkill js) -> -js.weight().doubleValue()
                        * (1.0 - MatchEngine.coverageOf(profile, js))))
                .limit(3)
                .map(JobSkill::skillId)
                .toList();
    }

    /** 优势技能(coverage ≥ 0.8 且等级达标)按 weight×coverage 降序取前 3(补步用)。 */
    private static List<Long> strengthIdsByPriority(StudentProfile profile,
                                                     JobRequirement requirement) {
        return requirement.skills().stream()
                .filter(js -> MatchEngine.coverageOf(profile, js) >= 0.8
                        && profile.levelOf(js.skillId()) >= js.minLevel())
                .sorted(Comparator.comparingDouble((JobSkill js) -> -js.weight().doubleValue()
                        * MatchEngine.coverageOf(profile, js)))
                .limit(3)
                .map(JobSkill::skillId)
                .toList();
    }

    // ------------------------------------------------------------------
    // 五维与总分装配(与 compute/totalScoreOf 单一实现)
    // ------------------------------------------------------------------

    /** 五维(各 round1)+ 总分(round1(五维和 − 硬约束));compute 与反事实共用。 */
    private Dimensions dimensions(StudentProfile profile, JobRequirement requirement,
                                  MatchEngine.ExperienceEvidence related,
                                  Map<Long, Double> affinity) {
        double skill = MatchEngine.round1(GraphSkillScorer.breakdown(
                profile, requirement, affinity, graphWeight).skillScore());
        double pref = MatchEngine.round1(MatchEngine.preferenceScore(profile, requirement));
        double bg = MatchEngine.round1(MatchEngine.backgroundScore(profile, requirement));
        double exp = MatchEngine.round1(related.score(profile));
        double pot = MatchEngine.round1(MatchEngine.potentialScore(profile));
        double penalty = hardPenalty(profile, requirement);
        double total = MatchEngine.round1(Math.max(0, skill + pref + bg + exp + pot - penalty));
        return new Dimensions(skill, pref, bg, exp, pot, penalty, total);
    }

    private record Dimensions(double skill, double pref, double bg,
                             double exp, double pot, double penalty, double total) {
    }
}