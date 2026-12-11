package com.dgut.skillmatch.eval;

import com.dgut.skillmatch.DbFixture;
import com.dgut.skillmatch.config.AppConfig;
import com.dgut.skillmatch.database.ConnectionManager;
import com.dgut.skillmatch.database.TransactionManager;
import com.dgut.skillmatch.graph.GraphLoader;
import com.dgut.skillmatch.graph.SkillGraph;
import com.dgut.skillmatch.ltr.FeatureExtractor;
import com.dgut.skillmatch.ltr.LtrModel;
import com.dgut.skillmatch.ltr.ModelEvaluator;
import com.dgut.skillmatch.ltr.ModelTrainer;
import com.dgut.skillmatch.ltr.SyntheticDataGenerator;
import com.dgut.skillmatch.model.Job;
import com.dgut.skillmatch.model.JobCategory;
import com.dgut.skillmatch.model.JobMajor;
import com.dgut.skillmatch.model.JobSkill;
import com.dgut.skillmatch.model.JobStatus;
import com.dgut.skillmatch.model.MatchResult;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.recommendation.GraphMatchEngine;
import com.dgut.skillmatch.recommendation.JobRequirement;
import com.dgut.skillmatch.recommendation.LtrMatchEngine;
import com.dgut.skillmatch.recommendation.MatchComparator;
import com.dgut.skillmatch.recommendation.MatchEngine;
import com.dgut.skillmatch.recommendation.MmrReranker;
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
import com.dgut.skillmatch.repository.UserDao;
import com.dgut.skillmatch.service.AccessService;
import com.dgut.skillmatch.service.RecommendationService;
import com.dgut.skillmatch.service.Session;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * v4.0 默认版本闸门(P9 预注册,{@code docs/pipeline/p9-requirements.md} §5):
 *
 * <ul>
 *   <li>G1:EV-02 的 30 组标注集上,v4 的 nDCG@5 / MRR / P@3 三项均不低于 v2.0;</li>
 *   <li>G2:四名演示学生 Top-1 不变(J01 / J03 / J01 / J04);</li>
 *   <li>G3:合成数据按学生划分的留出集 pairwise accuracy ≥0.75 且 AUC ≥0.80。</li>
 * </ul>
 *
 * 实现只报告实测结果并写 {@code docs/pipeline/eval-report-v4.md};
 * 闸门是否通过不影响测试本身(默认版本由 PM 按报告结论调整),但所有指标必须可复现。
 * 合成数据是课程级模拟,不是真实招聘数据(报告已写明)。
 */
class V4GateEvaluationTest {

    private static final Path REPORT = Paths.get("docs", "pipeline", "eval-report-v4.md");
    private static final List<String> DEMOS =
            List.of("student01", "student02", "student03", "student04");
    private static final List<Long> EXPECTED_TOP1 = List.of(1L, 3L, 1L, 4L);

    private record Demo(long userId, String username, String realName, long studentId) {
    }

    @Test
    @DisplayName("v4 闸门 G1/G2/G3:EV-02 标注集、四演示生 Top-1、留出集 pairwise/AUC,写 eval-report-v4.md")
    void evaluateGate() throws IOException {
        DbFixture.ensureReady();
        ConnectionManager manager = DbFixture.manager();
        Map<Long, JobRequirement> requirements = requirements(manager);

        LtrModel model = LtrModel.Repository.load();
        assertNotNull(model, "classpath 应内置 model/ltr-model.json(先运行 ModelTrainer)");

        // ---- G3:重新训练一次(与内置模型同种子/同数据),取留出集指标
        ModelTrainer.TrainingResult training = ModelTrainer.train(SyntheticDataGenerator.generate());
        boolean g3 = training.testPairwise() >= 0.75 && training.auc() >= 0.80;

        // ---- G1:EV-02 的 30 组标注集,v2 与 v4 各自排序
        SkillGraph graph = GraphLoader.load(manager);
        List<Ev02EvaluationTest.Sample> samples = Ev02EvaluationTest.annotatedSamples();
        double v2P3 = 0, v2Mrr = 0, v2Ndcg = 0, v4P3 = 0, v4Mrr = 0, v4Ndcg = 0;
        double v3P3 = 0, v3Mrr = 0, v3Ndcg = 0;
        int labeled = 0;
        for (Ev02EvaluationTest.Sample sample : samples) {
            List<Integer> v2Labels = rankedLabels(sample, requirements, null, graph);
            List<Integer> v4Labels = rankedLabels(sample, requirements, model, graph);
            List<Integer> v3Labels = rankedLabelsV3(sample, requirements, graph);
            ModelEvaluator.RankingMetrics m2 = ModelEvaluator.rankingOfLabels(v2Labels);
            ModelEvaluator.RankingMetrics m4 = ModelEvaluator.rankingOfLabels(v4Labels);
            ModelEvaluator.RankingMetrics m3 = ModelEvaluator.rankingOfLabels(v3Labels);
            v2P3 += m2.pAt3();
            v2Mrr += m2.mrr();
            v2Ndcg += m2.ndcgAt5();
            v4P3 += m4.pAt3();
            v4Mrr += m4.mrr();
            v4Ndcg += m4.ndcgAt5();
            v3P3 += m3.pAt3();
            v3Mrr += m3.mrr();
            v3Ndcg += m3.ndcgAt5();
            labeled += sample.labels().size();
        }
        int n = samples.size();
        v2P3 /= n;
        v2Mrr /= n;
        v2Ndcg /= n;
        v4P3 /= n;
        v4Mrr /= n;
        v4Ndcg /= n;
        v3P3 /= n;
        v3Mrr /= n;
        v3Ndcg /= n;
        boolean g1 = v4Ndcg >= v2Ndcg - 1e-9
                && v4Mrr >= v2Mrr - 1e-9
                && v4P3 >= v2P3 - 1e-9;
        // v3 自身验收(预注册规则:v4 不过时检查 v3)
        boolean v3Gate = v3Ndcg >= v2Ndcg - 1e-9
                && v3Mrr >= v2Mrr - 1e-9 && v3P3 >= v2P3 - 1e-9;

        // ---- G2:四名演示学生 v4 全链路 Top-1(v2/v3 对照)
        RecommendationService service = service(manager);
        List<String> v4Top1 = new ArrayList<>();
        List<String> v2Top1 = new ArrayList<>();
        List<String> v3Top1 = new ArrayList<>();
        boolean v3NoFallback = true;
        for (Demo demo : demos()) {
            Session session = new Session(demo.userId(), demo.username(), Role.STUDENT,
                    demo.realName());
            var v4Run = service.generate(session, demo.studentId(), "4.0");
            var v2Run = service.generate(session, demo.studentId(), "2.0");
            var v3Run = service.generate(session, demo.studentId(), "3.0");
            v4Top1.add(String.valueOf(v4Run.results().get(0).jobId()));
            v2Top1.add(String.valueOf(v2Run.results().get(0).jobId()));
            v3Top1.add(String.valueOf(v3Run.results().get(0).jobId()));
            if (!"3.0".equals(v3Run.algorithmVersion())
                    || v3Run.results().get(0).insights().fallbackReason() != null) {
                v3NoFallback = false;
            }
        }
        List<String> expected = EXPECTED_TOP1.stream().map(String::valueOf).toList();
        boolean g2 = v4Top1.equals(expected);
        // v3 自身验收:Top-1 不变 + 种子库不触发回退(EV-02 三项在 G1 段已比)
        v3Gate = v3Gate && v3Top1.equals(expected) && v3NoFallback;

        // ---- 模型回退:把模型路径指向不存在的文件 → 实算降级到 v3/v2 并记录原因
        List<Demo> demoList = demos();
        Demo first = demoList.get(0);
        String fallbackVersion;
        String fallbackReason;
        System.setProperty(LtrModel.Repository.MODEL_PROPERTY,
                "target/no-such-ltr-model.json");
        try {
            var fallback = service.generate(new Session(first.userId(), first.username(),
                    Role.STUDENT, first.realName()), first.studentId(), "4.0");
            fallbackVersion = fallback.algorithmVersion();
            fallbackReason = fallback.results().get(0).insights().fallbackReason();
        } finally {
            System.clearProperty(LtrModel.Repository.MODEL_PROPERTY);
        }
        boolean fallbackOk = ("3.0".equals(fallbackVersion) || "2.0".equals(fallbackVersion))
                && "LTR_MODEL_MISSING".equals(fallbackReason);

        // ---- 报告(实测数字,含诚实声明)
        boolean allPass = g1 && g2 && g3;
        String report = buildReport(training, g1, g2, g3, allPass, v3Gate,
                v2P3, v2Mrr, v2Ndcg, v3P3, v3Mrr, v3Ndcg, v4P3, v4Mrr, v4Ndcg, labeled,
                v2Top1, v4Top1, expected);
        Files.createDirectories(REPORT.getParent());
        Files.writeString(REPORT, report, StandardCharsets.UTF_8);

        System.out.println("==== v4.0 闸门实测 ====");
        System.out.println("[G1] v2 P@3/MRR/nDCG@5 = " + fmt(v2P3) + "/" + fmt(v2Mrr)
                + "/" + fmt(v2Ndcg) + "; v3 = " + fmt(v3P3) + "/" + fmt(v3Mrr)
                + "/" + fmt(v3Ndcg) + "; v4 = " + fmt(v4P3) + "/" + fmt(v4Mrr)
                + "/" + fmt(v4Ndcg) + " -> " + (g1 ? "PASS" : "FAIL"));
        System.out.println("[G2] v2 Top-1 = " + v2Top1 + "; v4 Top-1 = " + v4Top1
                + " -> " + (g2 ? "PASS" : "FAIL"));
        System.out.println("[G3] pairwise = " + fmt(training.testPairwise())
                + ", AUC = " + fmt(training.auc()) + " -> " + (g3 ? "PASS" : "FAIL"));
        System.out.println("[V3GATE] EV-02 不低于 v2;Top-1 = " + v3Top1
                + ";无回退 = " + v3NoFallback + " -> " + (v3Gate ? "PASS" : "FAIL"));
        System.out.println("[GATE] " + (allPass ? "PASS:默认版本可改为 4.0"
                : "FAIL:v4 未过闸门,按预注册规则降级检查 v3"));
        System.out.println("[FALLBACK] 模型缺失 → effective=" + fallbackVersion
                + ", reason=" + fallbackReason + " -> " + (fallbackOk ? "PASS" : "FAIL"));

        // ---- 断言:评估规模与指标合法(不按闸门结果断言,避免"为了绿而改门槛")
        assertEquals(30, labeled, "EV-02 标注集应为 30 组");
        assertTrue(v2P3 >= 0 && v2P3 <= 1 && v4P3 >= 0 && v4P3 <= 1);
        assertTrue(training.model().metrics().get("trainPairs") instanceof Number);
        assertTrue(fallbackOk, "模型缺失时必须回退 v3/v2 并记录 LTR_MODEL_MISSING,实测 "
                + fallbackVersion + "/" + fallbackReason);
        assertTrue(Files.exists(REPORT), "评估报告应写出");
    }

    // ------------------------------------------------------------ 排序与指标

    /** 对一名标注学生的 6 个标注岗位排序;model 为 null 时用 v2.0。 */
    private static List<Integer> rankedLabels(Ev02EvaluationTest.Sample sample,
                                              Map<Long, JobRequirement> requirements,
                                              LtrModel model, SkillGraph graph) {
        StudentProfile profile = sample.profile();
        long sid = profile.student().id();
        Map<Long, MatchResult> scored = new LinkedHashMap<>();
        LtrMatchEngine ltr = null;
        if (model != null) {
            Map<Long, Double> affinity = graph.ready()
                    ? new GraphMatchEngine(graph, 0.85, 50, 1e-6, 0.3, Map.of(), Map.of())
                    .affinity(profile)
                    : Map.of();
            FeatureExtractor extractor = new FeatureExtractor(affinity,
                    graph.ready() ? graph : null, Map.of(), LocalDateTime.now());
            ltr = new LtrMatchEngine(model, extractor);
        }
        for (Long jobId : sample.labels().keySet()) {
            JobRequirement requirement = requirements.get(jobId);
            scored.put(jobId, ltr == null
                    ? MatchEngine.compute(0, sid, profile, requirement)
                    : ltr.compute(0, sid, profile, requirement));
        }
        List<MatchResult> ordered = new ArrayList<>(scored.values());
        ordered.sort(MatchComparator.byScore(MatchComparator.publishedAtOf(
                ordered.stream().map(r -> requirements.get(r.jobId()).job()).toList())));
        if (ltr != null) {
            // v4 流水线含 MMR(Top-1 不变);为公平对比,两个版本都只做分数排序时
            // MMR 只会重排 Top-N,这里对 v4 按其流水线口径执行。
            ordered = MmrReranker.rerank(ordered, requirements, true).ordered();
        }
        List<Integer> labels = new ArrayList<>(ordered.size());
        for (MatchResult r : ordered) {
            labels.add(sample.labels().get(r.jobId()));
        }
        return labels;
    }

    /** v3.0 图谱引擎在同 6 个标注岗位上的排序(图谱未就绪 → 等价 v2)。 */
    private static List<Integer> rankedLabelsV3(Ev02EvaluationTest.Sample sample,
                                                Map<Long, JobRequirement> requirements,
                                                SkillGraph graph) {
        if (!graph.ready()) {
            return rankedLabels(sample, requirements, null, graph);
        }
        StudentProfile profile = sample.profile();
        GraphMatchEngine engine = new GraphMatchEngine(graph, 0.85, 50, 1e-6, 0.3,
                Map.of(), Map.of());
        Map<Long, MatchResult> scored = new LinkedHashMap<>();
        for (Long jobId : sample.labels().keySet()) {
            scored.put(jobId, engine.compute(0, profile.student().id(), profile,
                    requirements.get(jobId)));
        }
        List<MatchResult> ordered = new ArrayList<>(scored.values());
        ordered.sort(MatchComparator.byScore(MatchComparator.publishedAtOf(
                ordered.stream().map(r -> requirements.get(r.jobId()).job()).toList())));
        List<Integer> labels = new ArrayList<>(ordered.size());
        for (MatchResult r : ordered) {
            labels.add(sample.labels().get(r.jobId()));
        }
        return labels;
    }

    // ------------------------------------------------------------ 数据装配

    private static Map<Long, JobRequirement> requirements(ConnectionManager manager) {
        JobDao jobDao = new JobDao(manager);
        JobSkillDao jobSkillDao = new JobSkillDao(manager);
        JobMajorDao jobMajorDao = new JobMajorDao(manager);
        JobCategoryDao jobCategoryDao = new JobCategoryDao(manager);
        List<Job> published = jobDao.listAllForAdmin().stream()
                .filter(j -> j.status() == JobStatus.PUBLISHED)
                .map(j -> jobDao.findById(j.id()).orElse(null))
                .filter(java.util.Objects::nonNull)
                .toList();
        Map<Long, String> categoryNames = jobCategoryDao.list().stream()
                .collect(Collectors.toMap(JobCategory::id, JobCategory::name));
        Map<Long, List<JobSkill>> skillsByJob = jobSkillDao.listByJobIds(
                        published.stream().map(Job::id).toList()).stream()
                .collect(Collectors.groupingBy(JobSkill::jobId));
        Map<Long, List<JobMajor>> majorsByJob = jobMajorDao.listByJobIds(
                        published.stream().map(Job::id).toList()).stream()
                .collect(Collectors.groupingBy(JobMajor::jobId));
        Map<Long, JobRequirement> requirements = new LinkedHashMap<>();
        for (Job job : published) {
            requirements.put(job.id(), new JobRequirement(job,
                    categoryNames.getOrDefault(job.categoryId(), ""),
                    skillsByJob.getOrDefault(job.id(), List.of()),
                    majorsByJob.getOrDefault(job.id(), List.of())));
        }
        return requirements;
    }

    private static List<Demo> demos() {
        String in = DEMOS.stream().map(u -> "'" + u + "'").collect(Collectors.joining(", "));
        return DbFixture.manager().withConn(conn -> {
            DbFixture.guard(conn);
            List<Demo> list = new ArrayList<>();
            try (var ps = conn.prepareStatement(
                    "SELECT u.id, u.username, u.real_name, s.id FROM users u"
                            + " JOIN students s ON s.user_id = u.id"
                            + " WHERE u.username IN (" + in + ") AND u.role = 'STUDENT'")) {
                try (var rs = ps.executeQuery()) {
                    while (rs.next()) {
                        list.add(new Demo(rs.getLong(1), rs.getString(2),
                                rs.getString(3), rs.getLong(4)));
                    }
                }
            }
            list.sort(Comparator.comparing(demo -> DEMOS.indexOf(demo.username())));
            return list;
        });
    }

    private static RecommendationService service(ConnectionManager m) {
        return new RecommendationService(
                new AccessService(new UserDao(m), new StudentDao(m)),
                new TransactionManager(m), AppConfig.load(),
                new StudentDao(m), new MajorDao(m), new StudentSkillDao(m),
                new ProjectDao(m), new ExperienceDao(m), new CertificateDao(m),
                new CareerPreferenceDao(m), new JobDao(m), new JobSkillDao(m),
                new JobMajorDao(m), new JobCategoryDao(m),
                new RecommendationRunDao(m), new MatchResultDao(m), new AuditLogDao(m));
    }

    // ------------------------------------------------------------ 报告

    private static String buildReport(ModelTrainer.TrainingResult training,
                                      boolean g1, boolean g2, boolean g3, boolean allPass,
                                      boolean v3Gate,
                                      double v2P3, double v2Mrr, double v2Ndcg,
                                      double v3P3, double v3Mrr, double v3Ndcg,
                                      double v4P3, double v4Mrr, double v4Ndcg, int labeled,
                                      List<String> v2Top1, List<String> v4Top1,
                                      List<String> expected) {
        StringBuilder sb = new StringBuilder();
        sb.append("# v4.0 默认版本闸门评估报告\n\n");
        sb.append("> 预注册口径:docs/pipeline/p9-requirements.md §5。\n");
        sb.append("> **数据诚实声明**:训练/留出评估使用**合成数据**(课程级模拟,非真实招聘数据);")
                .append("G1 使用 EV-02 的 30 组人工标注样本。结论不外推为真实招聘效果。\n");
        sb.append("> 生成日期:").append(LocalDate.now()).append("\n\n");

        sb.append("## 1. 模型与训练(G3)\n\n");
        sb.append("- 特征:35 维,featureVersion 4.0\n");
        sb.append("- 训练/验证/测试对:").append(training.model().metrics().get("trainPairs"))
                .append(" / ").append(training.model().metrics().get("validPairs"))
                .append(" / ").append(training.model().metrics().get("testPairs")).append("\n");
        sb.append("- 验证集 pairwise accuracy:").append(fmt(training.validPairwise())).append("\n");
        sb.append("- 测试集 pairwise accuracy:").append(fmt(training.testPairwise()))
                .append(";AUC:").append(fmt(training.auc()))
                .append(";ECE:").append(fmt(training.ece())).append("\n");
        sb.append("- 测试集 P@3:").append(fmt(training.avgPrecisionAt3()))
                .append(";MRR:").append(fmt(training.avgMrr()))
                .append(";nDCG@5:").append(fmt(training.avgNdcgAt5())).append("\n");
        sb.append("- G3 门槛:pairwise ≥0.75 且 AUC ≥0.80 → **")
                .append(g3 ? "PASS" : "FAIL").append("**\n\n");

        sb.append("## 2. G1:EV-02 标注集(v2.0 vs v4.0)\n\n");
        sb.append("| 方法 | P@3 | MRR | nDCG@5 |\n| --- | ---: | ---: | ---: |\n");
        sb.append("| v2.0 | ").append(fmt(v2P3)).append(" | ").append(fmt(v2Mrr))
                .append(" | ").append(fmt(v2Ndcg)).append(" |\n");
        sb.append("| v3.0(预注册规则要求的对照) | ").append(fmt(v3P3)).append(" | ")
                .append(fmt(v3Mrr)).append(" | ").append(fmt(v3Ndcg)).append(" |\n");
        sb.append("| v4.0 | ").append(fmt(v4P3)).append(" | ").append(fmt(v4Mrr))
                .append(" | ").append(fmt(v4Ndcg)).append(" |\n\n");
        sb.append("标注样本:").append(labeled).append(" 组(5 名学生 × 6 岗位)。\n");
        sb.append("G1 门槛:三项均不低于 v2.0 → **").append(g1 ? "PASS" : "FAIL").append("**\n\n");

        sb.append("## 3. G2:四名演示学生 Top-1\n\n");
        sb.append("| 学生 | v2.0 Top-1 | v4.0 Top-1 | 期望 |\n| --- | --- | --- | --- |\n");
        for (int i = 0; i < expected.size(); i++) {
            sb.append("| ").append(DEMOS.get(i)).append(" | J").append(v2Top1.get(i))
                    .append(" | J").append(v4Top1.get(i)).append(" | J")
                    .append(expected.get(i)).append(" |\n");
        }
        sb.append("\nG2 门槛:v4 Top-1 与期望一致 → **").append(g2 ? "PASS" : "FAIL").append("**\n\n");

        sb.append("## 4. 闸门结论(预注册,未改阈值)\n\n");
        sb.append("v4 逐项:G1 ").append(g1 ? "PASS" : "FAIL")
                .append(";G2 ").append(g2 ? "PASS" : "FAIL")
                .append(";G3 ").append(g3 ? "PASS" : "FAIL").append("。\n");
        sb.append("v3 自身验收(EV-02 三项不低于 v2;四演示生 Top-1 不变;种子库不触发回退):**")
                .append(v3Gate ? "PASS" : "FAIL").append("**。\n\n");
        if (allPass) {
            sb.append("结论:三项全部通过 → **默认版本改为 4.0**。\n");
        } else if (v3Gate) {
            sb.append("结论:v4 未全部通过、v3 自身验收通过 → **默认版本改为 3.0**,")
                    .append("v4.0 保持可切换的实验性增强。\n");
        } else {
            sb.append("结论:v4 与 v3 均未通过 → **默认版本保持 2.0**(安全基线)。\n");
        }
        sb.append("\n无论落在哪一档,2.0/2.1/3.0/4.0 均保持可切换。\n");
        sb.append("\n## 5. 复现\n\n");
        sb.append("```bash\n");
        sb.append("SKILLMATCH_TEST_DB=skillmatch_test_alg mvn -B test -Dtest=V4GateEvaluationTest\n");
        sb.append("java -cp target/classes com.dgut.skillmatch.ltr.ModelTrainer\n");
        sb.append("```\n");
        return sb.toString();
    }

    private static String fmt(double value) {
        return String.format(java.util.Locale.ROOT, "%.4f", value);
    }
}
