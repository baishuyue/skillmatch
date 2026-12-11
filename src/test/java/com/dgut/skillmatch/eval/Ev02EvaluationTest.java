package com.dgut.skillmatch.eval;

import com.dgut.skillmatch.DbFixture;
import com.dgut.skillmatch.config.AppConfig;
import com.dgut.skillmatch.database.ConnectionManager;
import com.dgut.skillmatch.database.TransactionManager;
import com.dgut.skillmatch.model.CareerPreference;
import com.dgut.skillmatch.model.Certificate;
import com.dgut.skillmatch.model.EducationLevel;
import com.dgut.skillmatch.model.EmploymentType;
import com.dgut.skillmatch.model.Experience;
import com.dgut.skillmatch.model.Job;
import com.dgut.skillmatch.model.JobCategory;
import com.dgut.skillmatch.model.JobMajor;
import com.dgut.skillmatch.model.JobSkill;
import com.dgut.skillmatch.model.JobStatus;
import com.dgut.skillmatch.model.Major;
import com.dgut.skillmatch.model.MatchDetail;
import com.dgut.skillmatch.model.MatchLevel;
import com.dgut.skillmatch.model.MatchResult;
import com.dgut.skillmatch.model.Project;
import com.dgut.skillmatch.model.RemotePreference;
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
import com.dgut.skillmatch.repository.MatchResultDao;
import com.dgut.skillmatch.repository.ProjectDao;
import com.dgut.skillmatch.repository.RecommendationRunDao;
import com.dgut.skillmatch.repository.StudentDao;
import com.dgut.skillmatch.repository.StudentSkillDao;
import com.dgut.skillmatch.repository.UserDao;
import com.dgut.skillmatch.service.AccessService;
import com.dgut.skillmatch.service.RecommendationService;
import com.dgut.skillmatch.service.RecommendationService.GenerationResult;
import com.dgut.skillmatch.service.Session;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * EV-02 v2.0 算法评估(算法设计 §5):在 30 组人工标注样本上对比四条排序路径
 * (关键词哑基线 / 等权覆盖率基线 / v1.0 历史口径 computeV1 / v2.0),
 * 计算四方法 P@3 / P@5 / MRR / nDCG@5 / 高匹配命中率(哑基线无 0-100 总分,记 —),
 * 以及 v2.0 置信度与画像完整度的皮尔逊相关(验收 ≥0.8),写出 eval-report-v2.md。
 * 另附金标断言:四名种子演示学生 v2.0 下 Top-1 总分/等级/置信度
 * (张三 J01 91.3 HIGH 1.000、李四 J03 83.2 GOOD 1.000、王五 J01 52.0 LOW、
 * 赵六 J04 81.2 GOOD 0.925),且新生成 run 落 algorithm_version = 2.0。
 *
 * <p>样本口径:岗位取测试库 PUBLISHED 种子(J01-J10);5 名夹具学生画像
 * 在内存构造(等级/佐证/项目/偏好按档案类型设计),经 {@link MatchEngine}
 * 公开入口打分,不经 RecommendationService 落库;金标部分走 generate 全链路
 * (为演示学生新增推荐运行,预期写入不清理,与 EV-01 口径一致)。
 */
class Ev02EvaluationTest {

    /** 评估报告输出位置(surefire 工作目录 = 仓库根)。 */
    private static final Path REPORT_PATH = Paths.get("docs", "pipeline", "eval-report-v2.md");

    /** 标注等级:适合 2 / 一般 1 / 不适合 0(§5.2 三档)。 */
    private static final int FIT = 2;
    private static final int PARTIAL = 1;
    private static final int IRRELEVANT = 0;

    /** 种子岗位 id(与 skillmatch_test 库 jobs 表一致)。 */
    private static final long J01 = 1, J02 = 2, J03 = 3, J04 = 4, J05 = 5,
            J06 = 6, J07 = 7, J08 = 8, J09 = 9, J10 = 10;

    private static final List<String> DEMO_USERNAMES =
            List.of("student01", "student02", "student03", "student04");

    // ------------------------------------------------------------ 数据快照 record

    /** 一名标注夹具学生:画像 + 6 组标签 + 画像完整度(四维填充率)。 */
    record Sample(String tag, String archetype, StudentProfile profile,
                  Map<Long, Integer> labels, double fillCompleteness) {
    }

    /** v4 门禁复用(EV-02 同一 30 组标注集,不另造数据)。 */
    static List<Sample> annotatedSamples() {
        return List.of(sampleA(), sampleB(), sampleC(), sampleD(), sampleE());
    }

    /** 一组排序的四项指标(P@3 / P@5 / MRR / nDCG@5)。 */
    private record MethodMetrics(double pAt3, double pAt5, double mrr, double ndcgAt5) {
    }

    /** 一名学生的四方法评估结果(fitHits:v1/v2 中标注「适合」且总分 ≥70 的岗位数)。 */
    private record SampleEval(Sample sample, MethodMetrics keyword, MethodMetrics equalWeight,
                              MethodMetrics v10, MethodMetrics v20,
                              int v10FitHits, int v20FitHits) {
    }

    /** 演示学生金标行(generate 实测 Top-1)。 */
    private record GoldenRow(String username, String realName, long topJobId, String topJobTitle,
                             String totalScore, String confidence, MatchLevel level) {
    }

    /** 演示学生快照(users / students 运行时取数)。 */
    private record DemoStudent(long userId, String username, String realName, long studentId) {
    }

    // ------------------------------------------------------------ 评估主流程

    @Test
    @DisplayName("EV-02:30 组标注样本四方法指标 + 置信度-完整度相关 ≥0.8 + 四演示生金标,写出 eval-report-v2.md")
    void evaluateV2AgainstBaselinesAndGoldenStudents() throws IOException {
        DbFixture.ensureReady();
        assertEquals(10, DbFixture.count("jobs", "WHERE status = 'PUBLISHED'"),
                "种子岗位 J01-J10 应恰有 10 个 PUBLISHED(评估数据范围)");

        // ---- 岗位域:从测试库种子装配 JobRequirement(与 RecommendationService 同一口径)
        ConnectionManager m = DbFixture.manager();
        JobDao jobDao = new JobDao(m);
        JobSkillDao jobSkillDao = new JobSkillDao(m);
        JobMajorDao jobMajorDao = new JobMajorDao(m);
        JobCategoryDao jobCategoryDao = new JobCategoryDao(m);
        List<Long> publishedIds = jobDao.listAllForAdmin().stream()
                .filter(j -> j.status() == JobStatus.PUBLISHED)
                .map(j -> j.id())
                .collect(Collectors.toList());
        List<Job> published = new ArrayList<>();
        for (Long id : publishedIds) {
            jobDao.findById(id).ifPresent(published::add);
        }
        Map<Long, Job> jobsById = published.stream()
                .collect(Collectors.toMap(Job::id, job -> job));
        Map<Long, String> categoryNames = jobCategoryDao.list().stream()
                .collect(Collectors.toMap(JobCategory::id, JobCategory::name));
        Map<Long, List<JobSkill>> skillsByJob = jobSkillDao.listByJobIds(
                        published.stream().map(Job::id).toList()).stream()
                .collect(Collectors.groupingBy(JobSkill::jobId));
        Map<Long, List<JobMajor>> majorsByJob = jobMajorDao.listByJobIds(
                        published.stream().map(Job::id).toList()).stream()
                .collect(Collectors.groupingBy(JobMajor::jobId));
        Map<Long, JobRequirement> requirements = new HashMap<>();
        for (Job job : published) {
            requirements.put(job.id(), new JobRequirement(job,
                    categoryNames.getOrDefault(job.categoryId(), ""),
                    skillsByJob.getOrDefault(job.id(), List.of()),
                    majorsByJob.getOrDefault(job.id(), List.of())));
        }
        Map<Long, String> skillNameById = query("SELECT id, name FROM skills ORDER BY id",
                rs -> Map.entry(rs.getLong(1), rs.getString(2)))
                .stream().collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));

        // ---- 30 组标注样本:每人 2 适合 / 2 一般 / 2 不适合
        List<Sample> samples = List.of(sampleA(), sampleB(), sampleC(), sampleD(), sampleE());
        assertEquals(30, samples.stream().mapToInt(s -> s.labels().size()).sum(),
                "样本总量应为 30 组(5 学生 × 6 岗位)");
        for (Sample sample : samples) {
            assertEquals(6, sample.labels().size(), sample.archetype() + " 应覆盖 6 个岗位");
            assertEquals(2, sample.labels().values().stream()
                            .filter(g -> g == FIT).count(),
                    sample.archetype() + " 应有 2 个适合标注");
            assertEquals(2, sample.labels().values().stream()
                            .filter(g -> g == PARTIAL).count(),
                    sample.archetype() + " 应有 2 个一般标注");
            assertEquals(2, sample.labels().values().stream()
                            .filter(g -> g == IRRELEVANT).count(),
                    sample.archetype() + " 应有 2 个不适合标注");
            assertTrue(sample.labels().keySet().stream().allMatch(requirements::containsKey),
                    sample.archetype() + " 标注岗位都必须在 PUBLISHED 候选域内");
        }

        // ---- 逐学生:四方法各对 6 个标注岗位排序,算指标;攒相关性样本对
        List<SampleEval> evals = new ArrayList<>();
        List<double[]> correlationPairs = new ArrayList<>();
        for (Sample sample : samples) {
            long sid = sample.profile().student().id();
            Map<Long, MatchResult> v20 = new LinkedHashMap<>();
            Map<Long, MatchResult> v10 = new LinkedHashMap<>();
            for (Long jobId : sample.labels().keySet()) {
                JobRequirement requirement = requirements.get(jobId);
                v20.put(jobId, MatchEngine.compute(0, sid, sample.profile(), requirement));
                v10.put(jobId, MatchEngine.computeV1(0, sid, sample.profile(), requirement));
                correlationPairs.add(new double[]{
                        v20.get(jobId).confidence().doubleValue(), sample.fillCompleteness()});
            }
            // 关键词哑基线:必需技能名精确命中数(不看等级)。
            Set<String> studentSkillNames = sample.profile().skills().stream()
                    .map(sk -> skillNameById.get(sk.skillId()))
                    .filter(name -> name != null && !name.isBlank())
                    .collect(Collectors.toSet());
            Map<Long, Double> keywordScores = new LinkedHashMap<>();
            Map<Long, Double> equalScores = new LinkedHashMap<>();
            for (Long jobId : sample.labels().keySet()) {
                JobRequirement requirement = requirements.get(jobId);
                long hits = requirement.requiredSkills().stream()
                        .filter(js -> studentSkillNames.contains(js.skillName()))
                        .count();
                keywordScores.put(jobId, (double) hits);
                equalScores.put(jobId, equalWeightScore(sample.profile(), requirement));
            }
            evals.add(new SampleEval(sample,
                    metricsOf(rankByScore(keywordScores), sample.labels()),
                    metricsOf(rankByScore(equalScores), sample.labels()),
                    metricsOf(rankEngine(v10, jobsById), sample.labels()),
                    metricsOf(rankEngine(v20, jobsById), sample.labels()),
                    fitHits(v10, sample.labels()), fitHits(v20, sample.labels())));
        }
        assertEquals(30, correlationPairs.size(), "相关性样本对 = 30 组(逐岗位)");

        // ---- 金标:四名演示学生走 generate 全链路(v2.0 下 Top-1 应全部命中)
        List<GoldenRow> goldenRows = new ArrayList<>();
        Map<String, Long> runIdByUsername = new LinkedHashMap<>();
        RecommendationService service = recommendationService();
        for (DemoStudent demo : loadDemoStudents()) {
            // 金标固定 v2.0 口径,显式指定版本,不随配置默认值漂移
            GenerationResult generation = service.generate(
                    new Session(demo.userId(), demo.username(), Role.STUDENT, demo.realName()),
                    demo.studentId(), "2.0");
            runIdByUsername.put(demo.username(), generation.runId());
            MatchDetail top = generation.results().get(0);
            goldenRows.add(new GoldenRow(demo.username(), demo.realName(), top.jobId(),
                    top.jobTitle(), top.totalScore().toPlainString(),
                    top.confidence().toPlainString(), top.matchLevel()));
        }

        // ---- 汇总数字(实测,不推算)
        double keywordP3 = average(evals, e -> e.keyword().pAt3());
        double keywordP5 = average(evals, e -> e.keyword().pAt5());
        double keywordMrr = average(evals, e -> e.keyword().mrr());
        double keywordNdcg = average(evals, e -> e.keyword().ndcgAt5());
        double equalP3 = average(evals, e -> e.equalWeight().pAt3());
        double equalP5 = average(evals, e -> e.equalWeight().pAt5());
        double equalMrr = average(evals, e -> e.equalWeight().mrr());
        double equalNdcg = average(evals, e -> e.equalWeight().ndcgAt5());
        double v10P3 = average(evals, e -> e.v10().pAt3());
        double v10P5 = average(evals, e -> e.v10().pAt5());
        double v10Mrr = average(evals, e -> e.v10().mrr());
        double v10Ndcg = average(evals, e -> e.v10().ndcgAt5());
        double v20P3 = average(evals, e -> e.v20().pAt3());
        double v20P5 = average(evals, e -> e.v20().pAt5());
        double v20Mrr = average(evals, e -> e.v20().mrr());
        double v20Ndcg = average(evals, e -> e.v20().ndcgAt5());
        int v10FitHits = evals.stream().mapToInt(SampleEval::v10FitHits).sum();
        int v20FitHits = evals.stream().mapToInt(SampleEval::v20FitHits).sum();
        double pearsonR = pearson(correlationPairs);
        double fitTotal = evals.size() * 2L;

        // ---- 先落报告(评估证据),再做断言(失败时报告已可查)
        String report = buildReport(LocalDate.now(), samples, evals, goldenRows,
                new Aggregates(keywordP3, keywordP5, keywordMrr, keywordNdcg,
                        equalP3, equalP5, equalMrr, equalNdcg,
                        v10P3, v10P5, v10Mrr, v10Ndcg, v10FitHits / fitTotal,
                        v20P3, v20P5, v20Mrr, v20Ndcg, v20FitHits / fitTotal),
                pearsonR);
        Files.createDirectories(REPORT_PATH.getParent());
        Files.writeString(REPORT_PATH, report, StandardCharsets.UTF_8);
        assertTrue(Files.exists(REPORT_PATH), "评估报告应写入 docs/pipeline/eval-report-v2.md");
        assertTrue(Files.size(REPORT_PATH) > 0, "评估报告应非空(写入失败则测试失败)");

        // ---- 断言:指标落 [0,1];v2.0 P@3 / MRR 不低于 v1.0;相关系数 ≥0.8(§5.5)
        for (SampleEval eval : evals) {
            assertWithinUnitInterval(eval.keyword(), "关键词基线");
            assertWithinUnitInterval(eval.equalWeight(), "等权覆盖率基线");
            assertWithinUnitInterval(eval.v10(), "v1.0");
            assertWithinUnitInterval(eval.v20(), "v2.0");
        }
        assertTrue(v20P3 >= v10P3 - 1e-9,
                "v2.0 平均 P@3 应不低于 v1.0(§5.5):v2 " + fmt(v20P3) + " vs v1 " + fmt(v10P3));
        assertTrue(v20Mrr >= v10Mrr - 1e-9,
                "v2.0 平均 MRR 应不低于 v1.0(§5.5):v2 " + fmt(v20Mrr) + " vs v1 " + fmt(v10Mrr));
        assertTrue(pearsonR >= 0.8, "置信度与画像完整度皮尔逊相关应 ≥ 0.8(§5.5,30 组样本),实测 "
                + fmt(pearsonR));

        // ---- 金标断言:Top-1 岗位/总分/等级/置信度,张三新 run 落 2.0
        GoldenRow zhang = golden(goldenRows, "student01");
        GoldenRow li = golden(goldenRows, "student02");
        GoldenRow wang = golden(goldenRows, "student03");
        GoldenRow zhao = golden(goldenRows, "student04");
        assertGolden(zhang, J01, "91.3", MatchLevel.HIGH, "1.000");
        assertGolden(li, J03, "83.2", MatchLevel.GOOD, "1.000");
        assertGolden(wang, J01, "52.0", MatchLevel.LOW, "0.443");
        assertGolden(zhao, J04, "81.2", MatchLevel.GOOD, "0.925");
        assertEquals("2.0", DbFixture.queryString("SELECT algorithm_version"
                        + " FROM recommendation_runs WHERE id = " + runIdByUsername.get("student01")),
                "张三新生成 run 落 algorithm_version = 2.0(历史 1.0 行不动)");

        // ---- 证据输出(surefire 控制台)
        System.out.println("==== EV-02 v2.0 评估证据(实测) ====");
        System.out.println("关键词基线: P@3 " + fmt(keywordP3) + " / P@5 " + fmt(keywordP5)
                + " / MRR " + fmt(keywordMrr) + " / nDCG@5 " + fmt(keywordNdcg));
        System.out.println("等权覆盖率基线: P@3 " + fmt(equalP3) + " / P@5 " + fmt(equalP5)
                + " / MRR " + fmt(equalMrr) + " / nDCG@5 " + fmt(equalNdcg));
        System.out.println("v1.0: P@3 " + fmt(v10P3) + " / P@5 " + fmt(v10P5)
                + " / MRR " + fmt(v10Mrr) + " / nDCG@5 " + fmt(v10Ndcg)
                + " / 高匹配命中率 " + fmt(v10FitHits / fitTotal) + "(" + v10FitHits + "/10)");
        System.out.println("v2.0: P@3 " + fmt(v20P3) + " / P@5 " + fmt(v20P5)
                + " / MRR " + fmt(v20Mrr) + " / nDCG@5 " + fmt(v20Ndcg)
                + " / 高匹配命中率 " + fmt(v20FitHits / fitTotal) + "(" + v20FitHits + "/10)");
        System.out.println("皮尔逊相关(v2 置信度 vs 四维画像完整度,30 组) = " + fmt(pearsonR) + "(验收 ≥ 0.8)");
        for (GoldenRow row : goldenRows) {
            System.out.println("金标: " + row.username() + " " + row.realName() + " Top-1 J"
                    + row.topJobId() + " " + row.topJobTitle() + " 总分 " + row.totalScore()
                    + " " + row.level().label() + " 置信度 " + row.confidence());
        }
    }

    // ------------------------------------------------------------ 聚合数字容器

    /** 四方法平均指标 + v1/v2 高匹配命中率(哑基线无 0-100 总分,报告记 —)。 */
    private record Aggregates(double keywordP3, double keywordP5, double keywordMrr,
                              double keywordNdcg,
                              double equalP3, double equalP5, double equalMrr, double equalNdcg,
                              double v10P3, double v10P5, double v10Mrr, double v10Ndcg,
                              double v10HighHit,
                              double v20P3, double v20P5, double v20Mrr, double v20Ndcg,
                              double v20HighHit) {
    }

    // ------------------------------------------------------------ 排序与指标

    /** 引擎排序(A.7):总分 ↓,置信度 ↓,发布时间 ↓,岗位 id ↑。 */
    private static List<Long> rankEngine(Map<Long, MatchResult> results, Map<Long, Job> jobs) {
        List<Long> ids = new ArrayList<>(results.keySet());
        ids.sort((a, b) -> {
            int c = results.get(b).totalScore().compareTo(results.get(a).totalScore());
            if (c != 0) {
                return c;
            }
            c = results.get(b).confidence().compareTo(results.get(a).confidence());
            if (c != 0) {
                return c;
            }
            c = publishedAtOf(jobs.get(b)).compareTo(publishedAtOf(jobs.get(a)));
            if (c != 0) {
                return c;
            }
            return Long.compare(a, b);
        });
        return ids;
    }

    /** 哑基线排序:得分 ↓,岗位 id ↑(不涉及置信度/发布时间)。 */
    private static List<Long> rankByScore(Map<Long, Double> scores) {
        List<Long> ids = new ArrayList<>(scores.keySet());
        ids.sort((a, b) -> {
            int c = Double.compare(scores.get(b), scores.get(a));
            return c != 0 ? c : Long.compare(a, b);
        });
        return ids;
    }

    private static LocalDateTime publishedAtOf(Job job) {
        return job.publishedAt() == null ? LocalDateTime.MIN : job.publishedAt();
    }

    /**
     * 等权覆盖率基线(§5.4):所有技能权重视为相同,覆盖率 = min(等级/要求等级, 1),
     * 必需/优先各自取平均(无优先技能时优先覆盖率取必需值),总分 45 ×(0.75 必需 + 0.25 优先)。
     */
    private static double equalWeightScore(StudentProfile profile, JobRequirement r) {
        List<JobSkill> required = r.requiredSkills();
        List<JobSkill> preferred = r.preferredSkills();
        double reqCov = required.isEmpty() ? 0.0
                : required.stream().mapToDouble(js -> plainCoverage(profile, js))
                        .average().orElse(0.0);
        double prefCov = preferred.isEmpty() ? reqCov
                : preferred.stream().mapToDouble(js -> plainCoverage(profile, js))
                        .average().orElse(0.0);
        return 45.0 * (0.75 * reqCov + 0.25 * prefCov);
    }

    /** 未掌握为 0,达标封顶 1(与引擎 coverageOf 同式,权重不参与)。 */
    private static double plainCoverage(StudentProfile profile, JobSkill js) {
        int level = profile.levelOf(js.skillId());
        return level <= 0 ? 0.0 : Math.min((double) level / js.minLevel(), 1.0);
    }

    /** P@3 / P@5(分母固定 3 与 5,标注集恒 6 岗)、MRR(首个「适合」的倒数秩,无适合记 0)、nDCG@5。 */
    private static MethodMetrics metricsOf(List<Long> ranked, Map<Long, Integer> labels) {
        int fitAt3 = gradeCountInPrefix(ranked, labels, FIT, 3);
        int fitAt5 = gradeCountInPrefix(ranked, labels, FIT, 5);
        double mrr = 0.0;
        for (int i = 0; i < ranked.size(); i++) {
            if (labels.get(ranked.get(i)) == FIT) {
                mrr = 1.0 / (i + 1);
                break;
            }
        }
        return new MethodMetrics((double) fitAt3 / 3, (double) fitAt5 / 5, mrr,
                ndcgAt5(ranked, labels));
    }

    private static int gradeCountInPrefix(List<Long> ranked, Map<Long, Integer> labels,
            int grade, int prefix) {
        int count = 0;
        for (int i = 0; i < Math.min(prefix, ranked.size()); i++) {
            if (labels.get(ranked.get(i)) == grade) {
                count++;
            }
        }
        return count;
    }

    /** nDCG@5:增益 2^grade − 1(适合 3 / 一般 1 / 不适合 0),折损 log2(位次 + 1),IDCG 取标注理想排序前 5 位。 */
    private static double ndcgAt5(List<Long> ranked, Map<Long, Integer> labels) {
        double dcg = 0.0;
        for (int i = 0; i < Math.min(5, ranked.size()); i++) {
            dcg += gradeGain(labels.get(ranked.get(i))) / log2(i + 2);
        }
        List<Integer> ideal = new ArrayList<>(labels.values());
        ideal.sort(Comparator.reverseOrder());
        double idcg = 0.0;
        for (int i = 0; i < Math.min(5, ideal.size()); i++) {
            idcg += gradeGain(ideal.get(i)) / log2(i + 2);
        }
        return idcg <= 0.0 ? 0.0 : dcg / idcg;
    }

    private static double gradeGain(int grade) {
        return Math.pow(2.0, grade) - 1.0;
    }

    private static double log2(double value) {
        return Math.log(value) / Math.log(2.0);
    }

    /** 高匹配命中率分子:该学生在该引擎口径下「适合」标注岗位中总分 ≥ 70 的个数。 */
    private static int fitHits(Map<Long, MatchResult> results, Map<Long, Integer> labels) {
        int hits = 0;
        for (Map.Entry<Long, Integer> label : labels.entrySet()) {
            if (label.getValue() == FIT
                    && results.get(label.getKey()).totalScore().doubleValue() >= 70.0) {
                hits++;
            }
        }
        return hits;
    }

    /** 皮尔逊相关系数:x = v2.0 置信度,y = 四维画像完整度(技能/项目/实习/偏好各 0.25)。 */
    private static double pearson(List<double[]> pairs) {
        int n = pairs.size();
        double meanX = 0.0;
        double meanY = 0.0;
        for (double[] pair : pairs) {
            meanX += pair[0];
            meanY += pair[1];
        }
        meanX /= n;
        meanY /= n;
        double covariance = 0.0;
        double varianceX = 0.0;
        double varianceY = 0.0;
        for (double[] pair : pairs) {
            double dx = pair[0] - meanX;
            double dy = pair[1] - meanY;
            covariance += dx * dy;
            varianceX += dx * dx;
            varianceY += dy * dy;
        }
        if (varianceX <= 0.0 || varianceY <= 0.0) {
            return 0.0;
        }
        return covariance / Math.sqrt(varianceX * varianceY);
    }

    private static double average(List<SampleEval> evals,
            java.util.function.ToDoubleFunction<SampleEval> extractor) {
        return evals.stream().mapToDouble(extractor).average().orElse(0.0);
    }

    /** P@K / MRR / nDCG@5 均应落在 [0, 1] 天然区间。 */
    private static void assertWithinUnitInterval(MethodMetrics metrics, String method) {
        assertTrue(metrics.pAt3() >= 0.0 && metrics.pAt3() <= 1.0, method + " P@3 应在 [0,1]");
        assertTrue(metrics.pAt5() >= 0.0 && metrics.pAt5() <= 1.0, method + " P@5 应在 [0,1]");
        assertTrue(metrics.mrr() >= 0.0 && metrics.mrr() <= 1.0, method + " MRR 应在 [0,1]");
        assertTrue(metrics.ndcgAt5() >= 0.0 && metrics.ndcgAt5() <= 1.0,
                method + " nDCG@5 应在 [0,1]");
    }

    private static void assertGolden(GoldenRow row, long expectedJobId, String expectedTotal,
            MatchLevel expectedLevel, String expectedConfidence) {
        assertEquals(expectedJobId, row.topJobId(), row.realName() + " Top-1 岗位应为其最相关方向");
        assertEquals(expectedTotal, row.totalScore(),
                row.realName() + " Top-1 总分:v2.0 引擎总分公式未变,应与既有口径一致");
        assertEquals(expectedLevel, row.level(), row.realName() + " Top-1 等级");
        assertEquals(expectedConfidence, row.confidence(),
                row.realName() + " Top-1 置信度(P0-2 经历完整度新口径)");
    }

    private static GoldenRow golden(List<GoldenRow> rows, String username) {
        return rows.stream().filter(row -> row.username().equals(username))
                .findFirst().orElseThrow(() -> new IllegalStateException("缺少 " + username));
    }

    // ------------------------------------------------------------ 报告生成

    /** 种子岗位类别 id → 报告用简称(展示用途)。 */
    private static final Map<Long, String> CATEGORY_SHORT =
            Map.of(1L, "后端", 2L, "前端", 3L, "全栈", 4L, "测试", 5L, "算法",
                    6L, "数据分析", 7L, "运维", 8L, "产品", 9L, "运营", 10L, "嵌入式");

    private static String buildReport(LocalDate date, List<Sample> samples, List<SampleEval> evals,
            List<GoldenRow> goldenRows, Aggregates agg, double pearsonR) {
        StringBuilder sb = new StringBuilder();
        sb.append("# EV-02 推荐算法 v2.0 评估报告\n\n");
        sb.append("- 评估日期: ").append(date).append('\n');
        sb.append("- 评估脚本: src/test/java/com/dgut/skillmatch/eval/Ev02EvaluationTest.java"
                + "(mvn -B test -Dtest=Ev02EvaluationTest)\n");
        sb.append("- 数据范围: skillmatch_test 种子数据,J01-J10 共 10 个 PUBLISHED 岗位;"
                + "5 名标注学生画像内存构造,不落库;\n");
        sb.append("  金标部分走 RecommendationService.generate 全链路,为四名种子演示学生"
                + "新增推荐运行(预期写入不清理,与 EV-01 口径一致)。\n\n");

        sb.append("## 一、标注样本(30 组 = 5 学生 × 6 岗位,每人 2 适合 / 2 一般 / 2 不适合)\n\n");
        sb.append("| 学生 | 画像定位 | 技能(有佐证/总数) | 项目 | 实习 | 证书 | 偏好(类别/城市) |"
                + " 适合 | 一般 | 不适合 |\n");
        sb.append("|---|---|---|---|---|---|---|---|---|---|\n");
        for (SampleEval eval : evals) {
            Sample sample = eval.sample();
            StudentProfile profile = sample.profile();
            long evidenced = profile.skills().stream()
                    .filter(s -> s.evidence() != null && !s.evidence().isBlank()).count();
            String preferred = profile.preference() == null ? "未填 / 未填"
                    : categoryNameOf(profile.preference().preferredCategoryId()) + " / "
                    + orDash(profile.preference().preferredCity());
            sb.append("| ").append(sample.tag()).append(" | ").append(sample.archetype())
                    .append(" | ").append(evidenced).append('/').append(profile.skills().size())
                    .append(" | ").append(profile.projects().size())
                    .append(" | ").append(profile.experiences().size())
                    .append(" | ").append(profile.certificates().size())
                    .append(" | ").append(preferred)
                    .append(" | ").append(jobList(sample, FIT))
                    .append(" | ").append(jobList(sample, PARTIAL))
                    .append(" | ").append(jobList(sample, IRRELEVANT))
                    .append(" |\n");
        }
        sb.append('\n');

        sb.append("## 二、标注口径(§5.2 的操作化规则)\n\n");
        sb.append("- 核心技能 = 岗位技能中 REQUIRED 且 weight ≥ 2 者;核心差距 = max(0, 要求等级 − 学生等级),"
                + "未掌握按 0 级计。\n");
        sb.append("- 技能匹配 = 核心技能非空且全部达标(等级 ≥ 要求等级);城市匹配 = 偏好城市与岗位城市一致。\n");
        sb.append("- 方向匹配 = 同类别,或 全栈 ↔ {后端, 前端},或 算法 ↔ 数据分析(双向往返)。\n");
        sb.append("- 大族划分: 开发{后端, 前端, 全栈, 测试, 运维, 嵌入式} / 数据{算法, 数据分析} /"
                + " 泛文{产品, 运营};学生大族取偏好类别,无偏好的按技能主族。\n");
        sb.append("- 适合 = 方向匹配 ∧(技能匹配 ∨ 城市匹配)∧ 核心差距 ≤ 1 级。\n");
        sb.append("- 不适合 =(跨族 ∧ 技能不匹配)∨ 核心技能全部完全缺失(等级全 0)。\n");
        sb.append("- 一般 = 其余(方向匹配但核心缺口 ≥ 2 级或缺项,或技能匹配但方向/城市不符)。\n");
        sb.append("- 局限:标注由开发单人按上述规则打,未做双人独立标注一致性检验。\n\n");

        sb.append("## 三、基线定义(§5.4)\n\n");
        sb.append("- 关键词哑基线: 只统计必需技能名是否出现(名字精确相等),不比较等级;"
                + "排序键 = 命中数 ↓,岗位 id ↑。\n");
        sb.append("- 等权覆盖率基线: 所有技能权重视为相同,覆盖率 = min(等级 / 要求等级, 1);"
                + "总分 = 45 ×(0.75 × 必需均覆盖 + 0.25 × 优先均覆盖,无优先技能时优先取必需值);\n");
        sb.append("  排序键 = 总分 ↓,岗位 id ↑。\n");
        sb.append("- v1.0 历史口径: MatchEngine.computeV1(项目技术栈不做技能名归一化匹配,"
                + "经历完整度只认实习)。\n");
        sb.append("- v2.0: MatchEngine.compute(技能名归一化(SkillNormalizer)后匹配技术栈相关项目,"
                + "经历完整度认项目或实习,§6.3)。\n\n");

        sb.append("## 四、指标口径(§5.3)\n\n");
        sb.append("- P@K = 前 K 位中「适合」标注数 / K(K=3 / 5,每人标注 6 岗)。\n");
        sb.append("- MRR = 首个「适合」岗位的倒数秩(无适合记 0)。\n");
        sb.append("- nDCG@5: 增益 2^grade − 1(适合 3 / 一般 1 / 不适合 0),折损 log2(位次 + 1),"
                + "IDCG 取该学生标注的理想排序前 5 位。\n");
        sb.append("- 高匹配命中率 =「适合」标注且总分 ≥ 70 的岗位数 /「适合」标注数;"
                + "关键词与等权基线无 0-100 总分口径,记 —。\n");
        sb.append("- 引擎排序按 A.7: 总分 ↓,置信度 ↓,发布时间 ↓,岗位 id ↑;"
                + "哑基线无置信度维度,排序键 = 分数 ↓,岗位 id ↑。\n\n");

        sb.append("## 五、四方法指标明细(逐学生 × 方法)\n\n");
        sb.append("| 学生 | 方法 | P@3 | P@5 | MRR | nDCG@5 | 高匹配命中率 |\n");
        sb.append("|---|---|---|---|---|---|---|\n");
        for (SampleEval eval : evals) {
            appendMetricRow(sb, eval.sample().tag(), "关键词", eval.keyword(), null, null);
            appendMetricRow(sb, eval.sample().tag(), "等权覆盖率", eval.equalWeight(), null, null);
            appendMetricRow(sb, eval.sample().tag(), "v1.0", eval.v10(), eval.v10FitHits(), 2);
            appendMetricRow(sb, eval.sample().tag(), "v2.0", eval.v20(), eval.v20FitHits(), 2);
        }
        sb.append('\n');

        sb.append("## 六、四方法汇总(30 组样本平均)\n\n");
        sb.append("| 方法 | 平均 P@3 | 平均 P@5 | 平均 MRR | 平均 nDCG@5 | 高匹配命中率 |\n");
        sb.append("|---|---|---|---|---|---|\n");
        sb.append("| 关键词哑基线 | ").append(fmt(agg.keywordP3())).append(" | ")
                .append(fmt(agg.keywordP5())).append(" | ").append(fmt(agg.keywordMrr()))
                .append(" | ").append(fmt(agg.keywordNdcg())).append(" | — |\n");
        sb.append("| 等权覆盖率基线 | ").append(fmt(agg.equalP3())).append(" | ")
                .append(fmt(agg.equalP5())).append(" | ").append(fmt(agg.equalMrr()))
                .append(" | ").append(fmt(agg.equalNdcg())).append(" | — |\n");
        sb.append("| v1.0 历史口径 | ").append(fmt(agg.v10P3())).append(" | ")
                .append(fmt(agg.v10P5())).append(" | ").append(fmt(agg.v10Mrr()))
                .append(" | ").append(fmt(agg.v10Ndcg())).append(" | ")
                .append(fmt(agg.v10HighHit())).append(" |\n");
        sb.append("| v2.0 | ").append(fmt(agg.v20P3())).append(" | ")
                .append(fmt(agg.v20P5())).append(" | ").append(fmt(agg.v20Mrr()))
                .append(" | ").append(fmt(agg.v20Ndcg())).append(" | ")
                .append(fmt(agg.v20HighHit())).append(" |\n\n");
        sb.append("- 验收口径对照(§5.5): v2.0 平均 P@3 ").append(fmt(agg.v20P3()))
                .append(" vs v1.0 ").append(fmt(agg.v10P3())).append("(v2.0 ")
                .append(agg.v20P3() >= agg.v10P3() - 1e-9 ? "不低于" : "低于").append(" v1.0);")
                .append(" v2.0 平均 MRR ").append(fmt(agg.v20Mrr())).append(" vs v1.0 ")
                .append(fmt(agg.v10Mrr())).append("(v2.0 ")
                .append(agg.v20Mrr() >= agg.v10Mrr() - 1e-9 ? "不低于" : "低于").append(" v1.0)。\n\n");

        sb.append("## 七、置信度 × 画像完整度相关性(§5.5)\n\n");
        sb.append("- 口径: 30 组样本对 = 5 学生 × 6 岗位(置信度随画像为常量);"
                + "完整度 = 四维是否非空(技能 ≥ 1 / 项目 ≥ 1 / 实习 ≥ 1 / 偏好已填)计数 / 4,\n");
        sb.append("  与引擎 confidence 的画像字段同源。\n");
        sb.append("- 皮尔逊相关系数 r = ").append(fmt(pearsonR))
                .append("(验收目标 ≥ 0.8,如实记录实测值)。\n");
        sb.append("- 各学生完整度: ");
        for (SampleEval eval : evals) {
            sb.append(eval.sample().tag()).append(" = ")
                    .append(fmt(eval.sample().fillCompleteness())).append("; ");
        }
        sb.append("\n\n");

        sb.append("## 八、金标复核(四名种子演示学生,v2.0)\n\n");
        sb.append("| 演示学生 | 用户名 | Top-1 | 总分 | 等级 | 置信度 |\n");
        sb.append("|---|---|---|---|---|---|\n");
        for (GoldenRow row : goldenRows) {
            sb.append("| ").append(row.realName()).append(" | ").append(row.username())
                    .append(" | ").append(jobCode(row.topJobId())).append(' ')
                    .append(row.topJobTitle())
                    .append(" | ").append(row.totalScore())
                    .append(" | ").append(row.level().label())
                    .append(" | ").append(row.confidence()).append(" |\n");
        }
        sb.append('\n');
        sb.append("- 验收口径(§5.5): v2.0 Top-1 在四名演示学生上全部命中各自最相关方向"
                + "(张三 / 王五 → J01 Java 后端,李四 → J03 前端,赵六 → J04 数据分析);\n");
        sb.append("  总分与 v1.0 运行一致(引擎总分公式未动,变化只在置信度口径与技术栈匹配归一化)。\n");
        sb.append("- 张三本次新生成 run 的 algorithm_version = 2.0(历史 1.0 行不动,"
                + "见本测试与 RecommendationEmptyProfileTest 的断言)。\n\n");

        sb.append("## 九、局限性(不宣称真实招聘效果)\n\n");
        sb.append("- 样本规模 30 组(5 学生 × 6 岗位),规模小,不覆盖全部画像 / 岗位组合。\n");
        sb.append("- 标注由开发单人按操作化规则打标,未做双人独立标注;「适合 / 一般 / 不适合」"
                + "边界存在解释空间。\n");
        sb.append("- 岗位与画像均为课程种子数据(公司、岗位、人物皆为虚构),"
                + "结论只在种子数据范围内成立,不代表真实招聘市场效果。\n");
        sb.append("- 关键词 / 等权哑基线无 0-100 总分口径,高匹配命中率记 —;"
                + "其排序与引擎排序只在同一标注集上可比。\n");
        sb.append("- 本报告只呈现实测数字与验收口径对照,不设硬性阈值结论。\n");
        return sb.toString();
    }

    private static void appendMetricRow(StringBuilder sb, String tag, String method,
            MethodMetrics metrics, Integer fitHits, Integer fitTotal) {
        String hitRate = fitHits == null ? "—" : fitHits + "/" + fitTotal;
        sb.append("| ").append(tag).append(" | ").append(method)
                .append(" | ").append(fmt(metrics.pAt3()))
                .append(" | ").append(fmt(metrics.pAt5()))
                .append(" | ").append(fmt(metrics.mrr()))
                .append(" | ").append(fmt(metrics.ndcgAt5()))
                .append(" | ").append(hitRate).append(" |\n");
    }

    private static String jobList(Sample sample, int grade) {
        return sample.labels().entrySet().stream()
                .filter(e -> e.getValue() == grade)
                .map(e -> jobCode(e.getKey()))
                .sorted()
                .collect(Collectors.joining("、"));
    }

    private static String jobCode(long jobId) {
        return String.format(Locale.ROOT, "J%02d", jobId);
    }

    private static String categoryNameOf(Long categoryId) {
        return categoryId == null ? "未填"
                : CATEGORY_SHORT.getOrDefault(categoryId, "类别" + categoryId);
    }

    private static String orDash(String value) {
        return value == null || value.isBlank() ? "—" : value;
    }

    private static String fmt(double value) {
        return String.format(Locale.ROOT, "%.3f", value);
    }

    // ------------------------------------------------------------ 五名标注夹具学生

    /** S1 高匹配·后端全栈: 技能 8 项全佐证、双完整项目、一段相关实习、一证、偏好后端/东莞。 */
    private static Sample sampleA() {
        long sid = 9201;
        Major major = new Major(1, "计算机科学与技术", "计算机类");
        Student student = student(sid, major, "高匹配·后端全栈");
        List<StudentSkill> skills = List.of(
                sk(sid, 1, 5, "两个后端项目实践"), sk(sid, 24, 4, "数据库课程设计"),
                sk(sid, 9, 4, "校园二手交易平台后端框架"), sk(sid, 15, 3, "课程学习与缓存实践"),
                sk(sid, 5, 3, "小程序项目联调"), sk(sid, 21, 2, "课程学习"),
                sk(sid, 55, 4, "团队项目协作"), sk(sid, 49, 3, "服务器部署实践"));
        List<Project> projects = List.of(
                prj(1, sid, "校园二手交易平台", "后端开发", "Java,Spring Boot,MySQL,Redis",
                        "商品发布、检索与订单流程", "2026-03-01", "2026-06-30"),
                prj(2, sid, "在线选课系统", "全栈开发", "Java,Vue,MySQL",
                        "课表查询与选课冲突检测", "2025-09-01", "2025-12-30"));
        List<Experience> experiences = List.of(
                exp(1, sid, "星图科技", "Java 后端开发实习生", "2026-07-01", "2026-09-30",
                        "参与订单模块接口开发与缺陷修复"));
        List<Certificate> certificates = List.of(
                cert(1, sid, "软考初级程序员", "工业和信息化部", "2025-11-15", null));
        CareerPreference preference = pref(sid, 1L, "东莞", 5000, 7000,
                EmploymentType.BOTH, RemotePreference.ONSITE, "希望积累后端实战经验");
        StudentProfile profile = new StudentProfile(student, major, skills, projects,
                experiences, certificates, preference);
        return new Sample("S1", "高匹配·后端全栈", profile,
                Map.of(J01, FIT, J09, FIT, J02, PARTIAL, J06, PARTIAL,
                        J05, IRRELEVANT, J07, IRRELEVANT),
                4.0 / 4.0);
    }

    /** S2 中等·全栈偏后端: 7 项技能全佐证、一个全栈项目、无实习、偏好全栈/广州。 */
    private static Sample sampleB() {
        long sid = 9202;
        Major major = new Major(3, "网络工程", "计算机类");
        Student student = student(sid, major, "中等·全栈偏后端");
        List<StudentSkill> skills = List.of(
                sk(sid, 1, 3, "课程设计主导开发"), sk(sid, 24, 3, "图书系统数据库设计"),
                sk(sid, 9, 2, "课程学习"), sk(sid, 5, 3, "图书系统页面联调"),
                sk(sid, 21, 2, "课程学习"), sk(sid, 55, 3, "小组作业协作"),
                sk(sid, 49, 2, "课程实验"));
        List<Project> projects = List.of(
                prj(1, sid, "图书借阅管理系统", "全栈开发", "Java,Spring Boot,MySQL,Vue",
                        "借阅、归还与逾期提醒全流程", "2026-03-01", "2026-06-30"));
        CareerPreference preference = pref(sid, 3L, "广州", 4000, 7000,
                EmploymentType.BOTH, RemotePreference.ANY, "全栈方向都可接受");
        StudentProfile profile = new StudentProfile(student, major, skills, projects,
                List.of(), List.of(), preference);
        return new Sample("S2", "中等·全栈偏后端", profile,
                Map.of(J01, FIT, J09, FIT, J03, PARTIAL, J06, PARTIAL,
                        J05, IRRELEVANT, J08, IRRELEVANT),
                3.0 / 4.0);
    }

    /** S3 低匹配·佐证缺失: 8 项技能均无佐证,无项目/实习/证书/偏好(完整度 0.25,置信度低谷)。 */
    private static Sample sampleC() {
        long sid = 9203;
        Major major = new Major(1, "计算机科学与技术", "计算机类");
        Student student = student(sid, major, "低匹配·佐证缺失");
        List<StudentSkill> skills = List.of(
                sk(sid, 1, 3, null), sk(sid, 24, 3, null), sk(sid, 9, 2, null),
                sk(sid, 5, 3, null), sk(sid, 21, 2, null), sk(sid, 18, 2, null),
                sk(sid, 3, 2, null), sk(sid, 55, 2, null));
        StudentProfile profile = new StudentProfile(student, major, skills,
                List.of(), List.of(), List.of(), null);
        return new Sample("S3", "低匹配·佐证缺失", profile,
                Map.of(J01, FIT, J09, FIT, J02, PARTIAL, J03, PARTIAL,
                        J06, IRRELEVANT, J08, IRRELEVANT),
                1.0 / 4.0);
    }

    /** S4 偏前端: 项目技术栈写 "vue.js"(小写别名),v1.0 精确匹配不认、v2.0 归一化认(v1/v2 分歧点)。 */
    private static Sample sampleD() {
        long sid = 9204;
        Major major = new Major(10, "数字媒体技术", "计算机类");
        Student student = student(sid, major, "偏前端·技术栈别名");
        List<StudentSkill> skills = List.of(
                sk(sid, 5, 4, "电商前端改版主导"), sk(sid, 18, 4, "静态页面与表单"),
                sk(sid, 19, 4, "响应式布局实践"), sk(sid, 21, 3, "电商改版组件开发"),
                sk(sid, 1, 3, "接口联调基础"), sk(sid, 24, 3, "课程设计"),
                sk(sid, 9, 2, "课程学习"), sk(sid, 55, 3, "小组作业协作"));
        List<Project> projects = List.of(
                prj(1, sid, "电商平台前端改版", "前端开发", "vue.js",
                        "首页与购物车流程重构", "2026-05-01", "2026-08-30"));
        CareerPreference preference = pref(sid, 2L, "广州", 5000, 7000,
                EmploymentType.INTERNSHIP, RemotePreference.REMOTE, "前端实习优先");
        StudentProfile profile = new StudentProfile(student, major, skills, projects,
                List.of(), List.of(), preference);
        return new Sample("S4", "偏前端·技术栈小写别名(vue.js)", profile,
                Map.of(J03, FIT, J09, FIT, J01, PARTIAL, J02, PARTIAL,
                        J05, IRRELEVANT, J10, IRRELEVANT),
                3.0 / 4.0);
    }

    /** S5 偏数据分析·兼修全栈技能: 13 项技能,数据分析主修 + 后端/全栈兜底(跨族技能匹配但方向不符 → 一般)。 */
    private static Sample sampleE() {
        long sid = 9205;
        Major major = new Major(5, "数据科学与大数据技术", "计算机类");
        Student student = student(sid, major, "偏数据分析·兼修全栈");
        List<StudentSkill> skills = List.of(
                sk(sid, 2, 4, "行为分析项目建模"), sk(sid, 8, 4, "SQL 取数与清洗"),
                sk(sid, 36, 3, "分析项目数据处理"), sk(sid, 30, 2, "课程实验"),
                sk(sid, 37, 3, "推荐模型课程实践"), sk(sid, 39, 3, "课程实验"),
                sk(sid, 59, 2, "课程学习"), sk(sid, 34, 2, "报表制作"),
                sk(sid, 1, 3, "后端课程基础"), sk(sid, 24, 3, "课程设计"),
                sk(sid, 9, 2, "课程学习"), sk(sid, 5, 3, "全栈课程页面"),
                sk(sid, 21, 3, "全栈课程组件"));
        List<Project> projects = List.of(
                prj(1, sid, "电商用户行为分析", "数据分析", "Python,SQL,Pandas",
                        "复购与流失行为专项分析", "2026-05-01", "2026-08-30"));
        CareerPreference preference = pref(sid, 6L, "深圳", 5000, 9000,
                EmploymentType.INTERNSHIP, RemotePreference.ONSITE, "数据分析实习优先");
        StudentProfile profile = new StudentProfile(student, major, skills, projects,
                List.of(), List.of(), preference);
        return new Sample("S5", "偏数据分析·兼修全栈技能", profile,
                Map.of(J04, FIT, J05, FIT, J01, PARTIAL, J09, PARTIAL,
                        J02, IRRELEVANT, J08, IRRELEVANT),
                3.0 / 4.0);
    }

    private static Student student(long id, Major major, String name) {
        return new Student(id, id, "20249" + id, name, major.id(), "2024级",
                EducationLevel.BACHELOR, 2028, null, true);
    }

    private static StudentSkill sk(long studentId, long skillId, int level, String evidence) {
        return new StudentSkill(studentId, skillId, level, evidence);
    }

    private static Project prj(long id, long studentId, String name, String role,
            String techStack, String description, String start, String end) {
        return new Project(id, studentId, name, role, techStack, description,
                LocalDate.parse(start), LocalDate.parse(end), null);
    }

    private static Experience exp(long id, long studentId, String company, String position,
            String start, String end, String description) {
        return new Experience(id, studentId, company, position, LocalDate.parse(start),
                LocalDate.parse(end), description);
    }

    private static Certificate cert(long id, long studentId, String name, String issuer,
            String obtained, String score) {
        return new Certificate(id, studentId, name, issuer, LocalDate.parse(obtained), score);
    }

    private static CareerPreference pref(long studentId, Long categoryId, String city,
            Integer salaryMin, Integer salaryMax, EmploymentType employment,
            RemotePreference remote, String notes) {
        return new CareerPreference(studentId, categoryId, city, salaryMin, salaryMax,
                employment, remote, notes);
    }

    // ------------------------------------------------------------ 演示学生取数与装配

    private static List<DemoStudent> loadDemoStudents() {
        String inList = DEMO_USERNAMES.stream()
                .map(username -> "'" + username + "'")
                .collect(Collectors.joining(", "));
        List<DemoStudent> demos = query(
                "SELECT u.id, u.username, u.real_name, s.id FROM users u"
                        + " JOIN students s ON s.user_id = u.id"
                        + " WHERE u.username IN (" + inList + ") AND u.role = 'STUDENT'",
                rs -> new DemoStudent(rs.getLong(1), rs.getString(2),
                        rs.getString(3), rs.getLong(4)));
        assertEquals(DEMO_USERNAMES.size(), demos.size(), "四名演示学生均应存在于种子数据");
        return demos;
    }

    /** 通用只读查询(DbFixture 连接 + guard + 逐行映射,与 EV-01 同模式)。 */
    private static <T> List<T> query(String sql, RowMapper<T> mapper) {
        return DbFixture.manager().withConn(conn -> {
            DbFixture.guard(conn);
            List<T> rows = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement(sql);
                    ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    rows.add(mapper.map(rs));
                }
            }
            return rows;
        });
    }

    @FunctionalInterface
    private interface RowMapper<T> {
        T map(ResultSet rs) throws SQLException;
    }

    private static RecommendationService recommendationService() {
        ConnectionManager m = DbFixture.manager();
        return new RecommendationService(
                new AccessService(new UserDao(m), new StudentDao(m)),
                new TransactionManager(m),
                AppConfig.load(),
                new StudentDao(m), new MajorDao(m), new StudentSkillDao(m),
                new ProjectDao(m), new ExperienceDao(m), new CertificateDao(m),
                new CareerPreferenceDao(m), new JobDao(m), new JobSkillDao(m),
                new JobMajorDao(m), new JobCategoryDao(m),
                new RecommendationRunDao(m), new MatchResultDao(m), new AuditLogDao(m));
    }
}