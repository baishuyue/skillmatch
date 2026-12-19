package com.dgut.skillmatch.service;

import com.dgut.skillmatch.config.AppConfig;
import com.dgut.skillmatch.database.TransactionManager;
import com.dgut.skillmatch.exception.BusinessException;
import com.dgut.skillmatch.exception.ValidationException;
import com.dgut.skillmatch.graph.GraphLoader;
import com.dgut.skillmatch.graph.LearningPathFinder;
import com.dgut.skillmatch.graph.SkillGraph;
import com.dgut.skillmatch.ltr.CandidateGenerator;
import com.dgut.skillmatch.ltr.FeatureExtractor;
import com.dgut.skillmatch.ltr.LtrModel;
import com.dgut.skillmatch.model.AccessLevel;
import com.dgut.skillmatch.model.CareerPreference;
import com.dgut.skillmatch.model.Certificate;
import com.dgut.skillmatch.model.Experience;
import com.dgut.skillmatch.model.Job;
import com.dgut.skillmatch.model.JobMajor;
import com.dgut.skillmatch.model.JobSkill;
import com.dgut.skillmatch.model.LearningResource;
import com.dgut.skillmatch.model.MatchDetail;
import com.dgut.skillmatch.model.MatchResult;
import com.dgut.skillmatch.model.Major;
import com.dgut.skillmatch.model.Project;
import com.dgut.skillmatch.model.RecommendationRun;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.model.Student;
import com.dgut.skillmatch.model.StudentSkill;
import com.dgut.skillmatch.recommendation.AlgorithmVersion;
import com.dgut.skillmatch.recommendation.RecommendationPolicy;
import com.dgut.skillmatch.recommendation.SkillEvidence;
import com.dgut.skillmatch.recommendation.CounterfactualAnalyzer;
import com.dgut.skillmatch.recommendation.EvidenceRanker;
import com.dgut.skillmatch.recommendation.GraphMatchEngine;
import com.dgut.skillmatch.recommendation.GraphSkillScorer;
import com.dgut.skillmatch.recommendation.JobRequirement;
import com.dgut.skillmatch.recommendation.LtrMatchEngine;
import com.dgut.skillmatch.recommendation.MatchComparator;
import com.dgut.skillmatch.recommendation.MatchEngine;
import com.dgut.skillmatch.recommendation.MatchExplanation;
import com.dgut.skillmatch.recommendation.MmrReranker;
import com.dgut.skillmatch.recommendation.ProfileHasher;
import com.dgut.skillmatch.recommendation.StudentProfile;
import com.dgut.skillmatch.recommendation.IntentShortlist;
import com.dgut.skillmatch.recommendation.RequirementAudit;
import com.dgut.skillmatch.repository.AuditLogDao;
import com.dgut.skillmatch.repository.CareerPreferenceDao;
import com.dgut.skillmatch.repository.CertificateDao;
import com.dgut.skillmatch.repository.EvidencePreviewDao;
import com.dgut.skillmatch.repository.ExperienceDao;
import com.dgut.skillmatch.repository.JobCategoryDao;
import com.dgut.skillmatch.repository.JobDao;
import com.dgut.skillmatch.repository.JobMajorDao;
import com.dgut.skillmatch.repository.JobSkillDao;
import com.dgut.skillmatch.repository.LearningResourceDao;
import com.dgut.skillmatch.repository.MajorDao;
import com.dgut.skillmatch.repository.MatchResultDao;
import com.dgut.skillmatch.repository.ProjectDao;
import com.dgut.skillmatch.repository.RecommendationRunDao;
import com.dgut.skillmatch.repository.StudentDao;
import com.dgut.skillmatch.repository.StudentSkillDao;
import com.dgut.skillmatch.util.JdbcTimes;
import com.dgut.skillmatch.util.JsonUtils;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.PriorityQueue;
import java.util.function.Function;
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

    private RecommendationPolicy currentPolicy() {
        return tx.connectionManager().withConn(RecommendationPolicyStore::current);
    }

    public RecommendationPolicy policyForAdmin(Session session) {
        access.requireRole(session, Role.ADMIN);
        return currentPolicy();
    }

    /** 修改全局策略与审计同一事务提交。已生成的历史不重算。 */
    public void savePolicy(Session session, String code) {
        access.requireRole(session, Role.ADMIN);
        var policy = RecommendationPolicy.fromCode(code);
        tx.inTransaction(conn -> {
            RecommendationPolicyStore.save(conn, session, policy);
            auditLogDao.insert(conn, session.userId(), "RECOMMENDATION_POLICY_SET",
                    "recommendation_policy", 1L, JsonUtils.toJson(Map.of(
                            "policy", policy.code(), "engine", policy.engine().code())));
            return null;
        });
    }

    public boolean canReviewSkills(Session session) {
        access.requireRole(session, Role.STUDENT);
        return currentPolicy() == RecommendationPolicy.E1;
    }

    /** 学生本人主动预览 E1，不接受目标学生参数，也不生成运行、历史、审计或申请记录。 */
    public List<EvidenceRanker.Assessment> previewEvidence(Session session) {
        if (!canReviewSkills(session)) {
            throw new ValidationException("暂未开放技能核对，请刷新推荐页");
        }
        var snapshot = new EvidencePreviewDao(tx.connectionManager()).forStudentUser(session.userId());
        return EvidenceRanker.rank(snapshot.levels(), snapshot.jobs());
    }

    /** 生成结果(运行元数据 + Top-N 结果)。 */
    public record GenerationResult(long runId, String algorithmVersion, String profileHash,
                                    int candidateCount, int topN, List<MatchDetail> results) {
    }

    /** 正式入口不接收用户指定的引擎；每次重新读取管理员策略，一次运行只取一个快照。 */
    public GenerationResult generate(Session session, long studentId) {
        access.checkStudentAccess(session, studentId, AccessLevel.GENERATE);
        var policy = currentPolicy();
        return generateChecked(session, studentId, policy.engine(), policy == RecommendationPolicy.E1);
    }

    /** 管理员单次复核，不更改全局设置。先鉴权再解析，避免非法参数泄漏版本列表。 */
    public GenerationResult generate(Session session, long studentId, String algorithmVersion) {
        access.requireRole(session, Role.ADMIN);
        access.checkStudentAccess(session, studentId, AccessLevel.GENERATE);
        boolean evidence = RecommendationPolicy.E1.code().equals(algorithmVersion);
        return generateChecked(session, studentId, evidence ? RecommendationPolicy.E1.engine()
                : AlgorithmVersion.fromCode(algorithmVersion), evidence);
    }

    private GenerationResult generateChecked(Session session, long studentId, AlgorithmVersion requested,
                                              boolean evidence) {
        StudentProfile profile = loadProfile(studentId);
        requireNonEmptyProfile(profile);
        List<Job> candidates = jobDao.listPublishedForMatching();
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
        Map<Long, JobRequirement> requirements = new LinkedHashMap<>();
        for (Job job : candidates) {
            requirements.put(job.id(), new JobRequirement(job,
                    categoryNames.getOrDefault(job.categoryId(), ""),
                    skillsByJob.getOrDefault(job.id(), List.of()),
                    majorsByJob.getOrDefault(job.id(), List.of())));
        }
        Map<Long, LocalDateTime> publishedAt = MatchComparator.publishedAtOf(candidates);

        // 内存计算(无 I/O,可反复执行);按请求版本分发,2.1 增强异常回退 v2.0
        Computed computed = compute(requested, studentId, profile, requirements, publishedAt);
        // 把证据和综合排序绑定到同一批岗位/自评。未达可评分门槛时保留岗位，不伪造分数。
        var display = evidence ? SkillEvidence.attach(profile, requirements, computed.display()) : computed.display();
        String profileHash = ProfileHasher.hash(profile);

        long runId = tx.inTransaction(conn -> {
            GenerationWriteGuard.check(conn, session, studentId);
            long id = runDao.insert(conn, new RecommendationRun(0, studentId,
                    computed.effective().code(), profileHash, computed.candidateCount(),
                    computed.topN(), null));
            List<MatchResult> rows = new ArrayList<>(display.size());
            for (int i = 0; i < display.size(); i++) {
                rows.add(display.get(i).withRunAndRank(id, i + 1));
            }
            matchResultDao.insertBatch(conn, rows);
            if (session.role() != Role.STUDENT) {
                auditGenerate(conn, session, studentId, requested, computed, evidence);
            }
            return id;
        });
        return new GenerationResult(runId, RecommendationView.version(session, computed.effective().code()), profileHash,
                computed.candidateCount(), computed.topN(),
                RecommendationView.results(session, matchResultDao.listByRun(runId)));
    }

    // ------------------------------------------------------------ 版本计算(P9)

    /** 单次生成的内存结果:实际生效版本(+回退原因)与最终展示序(Top-N)。 */
    private record Computed(AlgorithmVersion effective, String fallbackReason,
                            List<MatchResult> display, int candidateCount, int topN) {
    }

    /** 反事实解释最多展示条数(P9 §3.2:前 5 条)。 */
    private static final int COUNTERFACTUAL_TOP_N = 5;

    /**
     * 回退原因口径(审计明细与 explanation 的 enhance 键记录,P9 §3.1 #4):
     * 图谱未就绪/加载失败直接用 {@link SkillGraph#fallbackReason()} 的口径
     * (GRAPH_NOT_READY / GRAPH_LOAD_ERROR),不在此另造字符串。
     */
    static final String FALLBACK_V21_ERROR = "V21_ENHANCE_ERROR";
    static final String FALLBACK_GRAPH_DISABLED = "GRAPH_DISABLED";
    static final String FALLBACK_V30_ERROR = "V30_GRAPH_ERROR";
    /** v4.0 回退原因(设计 §9.4:模型缺失/无效 → v3;开关关闭/推理异常同样降级)。 */
    static final String FALLBACK_LTR_DISABLED = "LTR_DISABLED";
    static final String FALLBACK_LTR_MODEL_MISSING = "LTR_MODEL_MISSING";
    static final String FALLBACK_V40_ERROR = "V40_INFERENCE_ERROR";

    /** 按请求版本分发计算;2.1/3.0 增强异常回退 2.0,增强永不让 generate 失败。 */
    private Computed compute(AlgorithmVersion requested, long studentId, StudentProfile profile,
                             Map<Long, JobRequirement> requirements,
                             Map<Long, LocalDateTime> publishedAt) {
        if (requested == AlgorithmVersion.V2_0) {
            return computeV20(studentId, profile, requirements, publishedAt);
        }
        if (requested == AlgorithmVersion.V2_1) {
            try {
                return computeV21Enhanced(studentId, profile, requirements, publishedAt);
            } catch (RuntimeException e) {
                return fallbackComputed(FALLBACK_V21_ERROR, requested, studentId,
                        profile, requirements, publishedAt);
            }
        }
        if (requested == AlgorithmVersion.V4_0) {
            return computeV40OrFallback(requested, studentId, profile, requirements, publishedAt);
        }
        // V3_0(其余唯一取值):开关关闭/未就绪/加载失败/引擎异常 →
        // 整体回退 v2.0 引擎并记录回退原因(设计 §10.2)。
        if (!config.graphEnabled()) {
            return fallbackComputed(FALLBACK_GRAPH_DISABLED, requested, studentId,
                    profile, requirements, publishedAt);
        }
        SkillGraph graph = GraphLoader.load(tx.connectionManager());
        if (!graph.ready()) {
            return fallbackComputed(graph.fallbackReason(), requested, studentId,
                    profile, requirements, publishedAt);
        }
        try {
            return computeV30Graph(graph, studentId, profile, requirements, publishedAt);
        } catch (RuntimeException e) {
            return fallbackComputed(FALLBACK_V30_ERROR, requested, studentId,
                    profile, requirements, publishedAt);
        }
    }

    /** v2.0 基线:MatchEngine.compute 逐岗位计算(逐位不变的安全基线),排序口径 A.7。 */
    private Computed computeV20(long studentId, StudentProfile profile,
                                Map<Long, JobRequirement> requirements,
                                Map<Long, LocalDateTime> publishedAt) {
        List<MatchResult> all = new ArrayList<>(requirements.size());
        for (JobRequirement requirement : requirements.values()) {
            all.add(MatchEngine.compute(0, studentId, profile, requirement));
        }
        all.sort(MatchComparator.byScore(publishedAt));
        int topN = Math.min(config.topN(), all.size());
        return new Computed(AlgorithmVersion.V2_0, null,
                new ArrayList<>(all.subList(0, topN)), all.size(), topN);
    }

    /**
     * v2.1:computeV21(五维口径同 v2.0,只换技能分公式)→ 同一排序口径 →
     * MMR 只重排 Top-N(λ=0.7,Top-1 恒不变)→ 反事实解释 →
     * explanation 追加 enhance 键(effectiveVersion/mmr/counterfactual)。
     */
    private Computed computeV21Enhanced(long studentId, StudentProfile profile,
                                         Map<Long, JobRequirement> requirements,
                                         Map<Long, LocalDateTime> publishedAt) {
        double gapPenalty = config.gapPenalty();
        List<MatchResult> all = new ArrayList<>(requirements.size());
        for (JobRequirement requirement : requirements.values()) {
            all.add(MatchEngine.computeV21(0, studentId, profile, requirement, gapPenalty));
        }
        all.sort(MatchComparator.byScore(publishedAt));
        int topN = Math.min(config.topN(), all.size());
        MmrReranker.Reranked reranked = MmrReranker.rerank(
                new ArrayList<>(all.subList(0, topN)), requirements, config.mmrEnabled());

        List<MatchResult> display = new ArrayList<>(reranked.ordered().size());
        for (MatchResult r : reranked.ordered()) {
            JobRequirement requirement = requirements.get(r.jobId());
            List<Map<String, Object>> counterfactual = new ArrayList<>();
            for (CounterfactualAnalyzer.Item item : CounterfactualAnalyzer.analyze(
                    profile, requirement,
                    p -> MatchEngine.computeV21(0, studentId, p, requirement, gapPenalty)
                            .totalScore().doubleValue(),
                    COUNTERFACTUAL_TOP_N)) {
                counterfactual.add(item.toMap());
            }
            Map<String, Object> mmr = new LinkedHashMap<>();
            mmr.put("applied", reranked.applied());
            mmr.put("rankBeforeMmr", reranked.rankBeforeMmr().get(r.jobId()));
            Map<String, Object> enhance = new LinkedHashMap<>();
            enhance.put("effectiveVersion", AlgorithmVersion.V2_1.code());
            enhance.put("requestedVersion", AlgorithmVersion.V2_1.code());
            enhance.put("mmr", mmr);
            enhance.put("counterfactual", counterfactual);
            display.add(r.withExplanation(
                    MatchExplanation.withEnhance(r.explanationJson(), enhance)));
        }
        return new Computed(AlgorithmVersion.V2_1, null, display, all.size(), topN);
    }

    /**
     * v3.0 图谱实算(P9 §3.3,设计 §5/§8.2):GraphMatchEngine 逐岗位计算 ——
     * 五维口径同 v2.0,只换技能分(0.7×精确覆盖 + 0.3×图谱覆盖 − 缺口惩罚,
     * 下限 0)并叠加硬约束软扣(核心必需未掌握 −2 / 学历未达 −5 / 毕业年份区间外 −3);
     * 同一排序口径(v3.0 不做 MMR 重排,设计 §5 未引入)→ 每行 explanation 追加
     * enhance 键:图谱覆盖率/置信比/路径证据(graph)+ 学习路径(learningPath)+
     * 反事实(counterfactual,同 v2.1 口径)。引擎异常由 compute() 整体兜底回退。
     */
    private Computed computeV30Graph(SkillGraph graph, long studentId, StudentProfile profile,
                                     Map<Long, JobRequirement> requirements,
                                     Map<Long, LocalDateTime> publishedAt) {
        return computeV30Graph(graph, studentId, profile, requirements, publishedAt,
                AlgorithmVersion.V3_0, null);
    }

    /**
     * v3.0 实算(可记录"从 v4 降级"口径):requested 为本次运行请求版本,
     * fallbackReason 非空时写入 enhance 并作为 Computed 的回退原因。
     */
    private Computed computeV30Graph(SkillGraph graph, long studentId, StudentProfile profile,
                                     Map<Long, JobRequirement> requirements,
                                     Map<Long, LocalDateTime> publishedAt,
                                     AlgorithmVersion requested, String fallbackReason) {
        Map<Long, String> resourceBySkill = new LinkedHashMap<>();
        Map<Long, Integer> hoursBySkill = new LinkedHashMap<>();
        List<LearningResource> resources =
                new LearningResourceDao(tx.connectionManager()).listAll();
        for (LearningResource resource : resources) {
            resourceBySkill.putIfAbsent(resource.skillId(), resource.title());
            if (resource.estimatedHours() != null) {
                hoursBySkill.putIfAbsent(resource.skillId(), resource.estimatedHours());
            }
        }
        GraphMatchEngine engine = new GraphMatchEngine(graph, config.pprDamping(),
                config.pprMaxIterations(), config.pprTolerance(), config.graphWeight(),
                resourceBySkill, hoursBySkill);
        GraphMatchEngine.Prepared prepared = engine.prepare(profile);
        List<MatchResult> selected = selectGraphTop(requirements.values(), config.topN(),
                MatchComparator.byScore(publishedAt), job -> prepared.compute(0, studentId, job));
        int topN = selected.size();
        List<MatchResult> display = new ArrayList<>(topN);
        for (MatchResult r : selected) {
            JobRequirement requirement = requirements.get(r.jobId());
            GraphSkillScorer.SkillBreakdown breakdown = prepared.breakdown(requirement);
            Map<String, Object> graphInfo = new LinkedHashMap<>();
            graphInfo.put("coverage", breakdown.graphCoverage());
            graphInfo.put("confidence", breakdown.graphConfidence());
            graphInfo.put("paths", engine.graphPaths(profile, requirement));
            List<Map<String, Object>> learningPath = new ArrayList<>();
            for (LearningPathFinder.Step step : engine.learningPath(profile, requirement)) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("skill", step.skillName());
                item.put("resource", step.resource());
                item.put("hours", step.hours());
                learningPath.add(item);
            }
            List<Map<String, Object>> counterfactual = new ArrayList<>();
            for (CounterfactualAnalyzer.Item item : prepared.counterfactuals(
                    requirement, COUNTERFACTUAL_TOP_N)) {
                counterfactual.add(item.toMap());
            }
            Map<String, Object> enhance = new LinkedHashMap<>();
            enhance.put("effectiveVersion", AlgorithmVersion.V3_0.code());
            enhance.put("requestedVersion", requested.code());
            if (fallbackReason != null) {
                enhance.put("fallbackReason", fallbackReason);
            }
            // 仅在最终 Top-N 上生成，每行复用本次计算的输入，不追加数据库往返。
            RequirementAudit.tryCapture(profile, requirement).ifPresent(audit -> {
                enhance.put("requirements", audit);
                enhance.put("intent", IntentShortlist.capture(profile, requirement));
            });
            enhance.put("graph", graphInfo);
            enhance.put("learningPath", learningPath);
            enhance.put("counterfactual", counterfactual);
            display.add(r.withExplanation(
                    MatchExplanation.withEnhance(r.explanationJson(), enhance)));
        }
        return new Computed(AlgorithmVersion.V3_0, fallbackReason, display, requirements.size(), topN);
    }

    /**
     * 每个岗位仍按输入顺序完整实算（包括未入选项的说明生成及异常），只限制同时保留的结果数。
     * 同分仍依赖现有比较器，完全相等时保留输入顺序，与 List.sort 一致。
     */
    static <I, R> List<R> selectGraphTop(Collection<I> inputs, int limit,
                                         Comparator<R> order, Function<I, R> compute) {
        if (limit >= inputs.size() || limit < 0) {
            List<R> all = new ArrayList<>(inputs.size());
            for (I input : inputs) all.add(compute.apply(input));
            all.sort(order);
            // 保留原先对于非法负上限的失败语义。
            return all.subList(0, Math.min(limit, all.size()));
        }
        record Entry<T>(T value, int ordinal) {}
        Comparator<Entry<R>> bestFirst = Comparator.<Entry<R>, R>comparing(Entry::value, order)
                .thenComparingInt(Entry::ordinal);
        PriorityQueue<Entry<R>> retained = new PriorityQueue<>(Math.max(1, limit), bestFirst.reversed());
        int ordinal = 0;
        for (I input : inputs) {
            R value = compute.apply(input);
            if (limit > 0) {
                if (retained.size() < limit) {
                    retained.add(new Entry<>(value, ordinal));
                } else if (order.compare(value, retained.element().value()) < 0) {
                    retained.remove();
                    retained.add(new Entry<>(value, ordinal));
                }
            }
            ordinal++;
        }
        return retained.stream().sorted(bestFirst).map(Entry::value).toList();
    }

    /**
     * v4.0 入口与回退链(设计 §9.4):开关关闭 → 回退;模型缺失/无效 → 回退 v3.0
     * (图谱可用时实算),图谱也不可用 → 回退 v2.0;推理异常同样降级。
     * 回退永不抛错,effectiveVersion 永远记实际生效版本。
     */
    private Computed computeV40OrFallback(AlgorithmVersion requested, long studentId,
                                          StudentProfile profile,
                                          Map<Long, JobRequirement> requirements,
                                          Map<Long, LocalDateTime> publishedAt) {
        if (!config.ltrEnabled()) {
            return fallbackV40(FALLBACK_LTR_DISABLED, requested, studentId,
                    profile, requirements, publishedAt);
        }
        LtrModel model = LtrModel.Repository.load(config.ltrModelPath());
        if (model == null) {
            return fallbackV40(FALLBACK_LTR_MODEL_MISSING, requested, studentId,
                    profile, requirements, publishedAt);
        }
        try {
            return computeV40(model, studentId, profile, requirements, publishedAt);
        } catch (RuntimeException e) {
            return fallbackV40(FALLBACK_V40_ERROR, requested, studentId,
                    profile, requirements, publishedAt);
        }
    }

    /** v4 回退:能跑 v3 就实算 v3(记录 requested=4.0 + 回退原因),否则 v2。 */
    private Computed fallbackV40(String reason, AlgorithmVersion requested, long studentId,
                                 StudentProfile profile, Map<Long, JobRequirement> requirements,
                                 Map<Long, LocalDateTime> publishedAt) {
        if (config.graphEnabled()) {
            SkillGraph graph = GraphLoader.load(tx.connectionManager());
            if (graph.ready()) {
                try {
                    return computeV30Graph(graph, studentId, profile, requirements,
                            publishedAt, requested, reason);
                } catch (RuntimeException ignored) {
                    // 继续降级到 v2(回退链不因 v3 失败而中断)
                }
            }
        }
        return fallbackComputed(reason, requested, studentId, profile, requirements, publishedAt);
    }

    /**
     * v4.0 实算:多路召回 → 35 维特征 → Pairwise LR 原始分 → Platt 校准 →
     * MMR 重排(λ=0.7,Top-1 不变)→ 特征归因 + 反事实解释。
     * 总分 = 100×校准概率;五维分为 v2.0 规则分解,仅作展示参考。
     */
    private Computed computeV40(LtrModel model, long studentId, StudentProfile profile,
                                Map<Long, JobRequirement> requirements,
                                Map<Long, LocalDateTime> publishedAt) {
        LocalDateTime now = JdbcTimes.now();
        SkillGraph graph = null;
        GraphMatchEngine graphEngine = null;
        Map<Long, Double> affinity = Map.of();
        if (config.graphEnabled()) {
            SkillGraph loaded = GraphLoader.load(tx.connectionManager());
            if (loaded.ready()) {
                graph = loaded;
                graphEngine = new GraphMatchEngine(loaded,
                        config.pprDamping(), config.pprMaxIterations(), config.pprTolerance(),
                        config.graphWeight(), Map.of(), Map.of());
                affinity = graphEngine.affinity(profile);
            }
        }
        FeatureExtractor extractor = new FeatureExtractor(affinity, graph, Map.of(), now);
        CandidateGenerator.Result recall = CandidateGenerator.recall(profile, requirements,
                extractor, Map.of(), now);
        LtrMatchEngine engine = new LtrMatchEngine(model, extractor);

        List<MatchResult> all = new ArrayList<>();
        for (long jobId : recall.jobIds()) {
            JobRequirement requirement = requirements.get(jobId);
            if (requirement != null) {
                all.add(engine.compute(0, studentId, profile, requirement));
            }
        }
        all.sort(MatchComparator.byScore(publishedAt));
        int topN = Math.min(config.topN(), all.size());
        MmrReranker.Reranked reranked = MmrReranker.rerank(
                new ArrayList<>(all.subList(0, topN)), requirements, config.mmrEnabled());

        List<MatchResult> display = new ArrayList<>(reranked.ordered().size());
        for (MatchResult r : reranked.ordered()) {
            JobRequirement requirement = requirements.get(r.jobId());
            LtrMatchEngine.Score score = engine.scoreOf(profile, requirement);
            List<Map<String, Object>> counterfactual = new ArrayList<>();
            for (CounterfactualAnalyzer.Item item : engine.counterfactuals(
                    profile, requirement, graphEngine, COUNTERFACTUAL_TOP_N)) {
                counterfactual.add(item.toMap());
            }
            Map<String, Object> ltr = new LinkedHashMap<>();
            ltr.put("rawScore", round4(score.rawScore()));
            ltr.put("probability", round4(score.probability()));
            ltr.put("topFeatures", score.topFeatures());
            Map<String, Object> mmr = new LinkedHashMap<>();
            mmr.put("applied", reranked.applied());
            mmr.put("rankBeforeMmr", reranked.rankBeforeMmr().get(r.jobId()));
            Map<String, Object> enhance = new LinkedHashMap<>();
            enhance.put("effectiveVersion", AlgorithmVersion.V4_0.code());
            enhance.put("requestedVersion", AlgorithmVersion.V4_0.code());
            enhance.put("ltr", ltr);
            enhance.put("recall", recall.channels());
            enhance.put("mmr", mmr);
            enhance.put("counterfactual", counterfactual);
            display.add(r.withExplanation(
                    MatchExplanation.withEnhance(r.explanationJson(), enhance)));
        }
        return new Computed(AlgorithmVersion.V4_0, null, display, all.size(), topN);
    }

    private static double round4(double value) {
        return Math.round(value * 10000.0) / 10000.0;
    }

    /**
     * 回退计算:直接走 v2.0 引擎(分数与排序逐位一致),
     * explanation 的 enhance 键记录 requestedVersion 与 fallbackReason(P9 §3.1 #4)。
     */
    private Computed fallbackComputed(String fallbackReason, AlgorithmVersion requested,
                                      long studentId, StudentProfile profile,
                                      Map<Long, JobRequirement> requirements,
                                      Map<Long, LocalDateTime> publishedAt) {
        Computed base = computeV20(studentId, profile, requirements, publishedAt);
        List<MatchResult> display = new ArrayList<>(base.display().size());
        for (MatchResult r : base.display()) {
            Map<String, Object> enhance = new LinkedHashMap<>();
            enhance.put("effectiveVersion", AlgorithmVersion.V2_0.code());
            enhance.put("requestedVersion", requested.code());
            enhance.put("fallbackReason", fallbackReason);
            display.add(r.withExplanation(
                    MatchExplanation.withEnhance(r.explanationJson(), enhance)));
        }
        return new Computed(AlgorithmVersion.V2_0, fallbackReason, display,
                base.candidateCount(), base.topN());
    }

    /** 代生成审计(P9 §3.4):记录实际生效版本;回退时另记请求版本与回退原因。 */
    private void auditGenerate(Connection conn, Session session, long studentId,
                               AlgorithmVersion requested, Computed computed, boolean evidence) throws SQLException {
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("operator", session.username());
        detail.put("operatorRole", session.role().name());
        detail.put("studentId", studentId);
        detail.put("action", "GENERATE_RECOMMENDATION");
        detail.put("candidateCount", computed.candidateCount());
        detail.put("topN", computed.topN());
        detail.put("algorithmVersion", computed.effective().code());
        detail.put("policy", evidence ? RecommendationPolicy.E1.code() : requested.code());
        if (computed.fallbackReason() != null) {
            detail.put("requestedVersion", requested.code());
            detail.put("fallbackReason", computed.fallbackReason());
        }
        auditLogDao.insert(conn, session.userId(), "RECOMMENDATION_GENERATE",
                "student", studentId, JsonUtils.toJson(detail));
    }
    /** 推荐历史(E.9):本人/辅导员(已授权)/管理员可见。 */
    public List<RecommendationRun> listRuns(Session session, long studentId) {
        access.checkStudentAccess(session, studentId, AccessLevel.READ);
        return runDao.listByStudent(studentId, 50).stream().map(r -> RecommendationView.run(session, r)).toList();
    }

    /** 指定运行的完整结果(先校验数据权限)。 */
    public List<MatchDetail> getRunResults(Session session, long runId) {
        RecommendationRun run = runDao.findById(runId).orElse(null);
        if (run == null) {
            throw new ValidationException("推荐记录不存在");
        }
        access.checkStudentAccess(session, run.studentId(), AccessLevel.READ);
        return RecommendationView.results(session, matchResultDao.listByRun(runId));
    }

    /** 最近一次运行的结果(学生首页 E.2 / AI 辅导场景用)。 */
    public GenerationResult latestRun(Session session, long studentId) {
        SavedRun saved = latestSavedRun(session, studentId);
        return saved == null ? null : saved.result();
    }

    /** 页面显示的时间与入榜岗位必须来自同一次已授权运行。 */
    public record SavedRun(LocalDateTime createdAt, GenerationResult result) {}

    public SavedRun latestSavedRun(Session session, long studentId) {
        access.checkStudentAccess(session, studentId, AccessLevel.READ);
        List<RecommendationRun> runs = runDao.listByStudent(studentId, 1);
        if (runs.isEmpty()) {
            return null;
        }
        RecommendationRun latest = runs.get(0);
        return new SavedRun(latest.createdAt(), new GenerationResult(latest.id(),
                RecommendationView.version(session, latest.algorithmVersion()), latest.profileHash(),
                latest.candidateCount(), latest.topN(),
                RecommendationView.results(session, matchResultDao.listByRun(latest.id()))));
    }

    /** 匹配详情页(E.8):某次运行内单岗位结果。 */
    public MatchDetail getMatchDetail(Session session, long runId, long jobId) {
        return getMatchSnapshot(session, runId, jobId).detail();
    }

    /** 复用同一次权限检查读取的推荐时间。不可用当前时间、岗位更新时间或最新推荐替代。 */
    public record MatchSnapshot(MatchDetail detail, java.time.LocalDateTime createdAt) {}

    public MatchSnapshot getMatchSnapshot(Session session, long runId, long jobId) {
        RecommendationRun run = runDao.findById(runId).orElse(null);
        if (run == null) {
            throw new ValidationException("推荐记录不存在");
        }
        access.checkStudentAccess(session, run.studentId(), AccessLevel.READ);
        return new MatchSnapshot(RecommendationView.detail(session,
                matchResultDao.findInRun(runId, jobId).orElse(null)), run.createdAt());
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
}