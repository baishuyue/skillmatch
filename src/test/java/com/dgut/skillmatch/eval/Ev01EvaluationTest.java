package com.dgut.skillmatch.eval;

import com.dgut.skillmatch.DbFixture;
import com.dgut.skillmatch.config.AppConfig;
import com.dgut.skillmatch.database.ConnectionManager;
import com.dgut.skillmatch.database.TransactionManager;
import com.dgut.skillmatch.model.MatchDetail;
import com.dgut.skillmatch.model.Role;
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
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * EV-01 推荐引擎评估脚本:在 skillmatch_test 库的种子演示数据上,
 * 对 RecommendationService.generate 的引擎排序与「关键词必需技能」哑基线
 * 各计算 P@3 / P@5 / MRR,并把评估报告写到 docs/pipeline/eval-report.md。
 *
 * <p>评估口径:
 * <ul>
 * <li>ground truth:一个 PUBLISHED 岗位对学生「相关」⟺ jobs.category_id
 *     = 该学生 career_preferences.preferred_category_id(两列均指向 job_categories.id);</li>
 * <li>基线:score(job) = 岗位 job_skills 中 importance='REQUIRED' 的技能名
 *     与学生 student_skills 技能名(取 skills.name)精确相等的个数;
 *     全部 PUBLISHED 岗位按 score 降序、job id 升序排序;</li>
 * <li>P@K = 前 K 个结果中相关岗位数 ÷ K(结果不足 K 个时分母取实际结果数 min(K, n));
 *     MRR = 第一个相关结果名次的倒数(名次从 1 起),无相关结果记 0;</li>
 * <li>断言:每个指标落 [0, 1](fail-not-skip,不设硬性质量阈值、不比较引擎与基线优劣);</li>
 * <li>数据:只读种子演示数据;每次评估经 generate 为演示学生新增推荐运行
 *     (recommendation_runs / match_results 行),属预期写入,不做清理
 *     (DbFixture.wipeTestRows 只清 t- 前缀测试行,不触碰演示用户,已核对)。</li>
 * </ul>
 */
class Ev01EvaluationTest {

    /** 四名种子演示学生(DataSeeder 演示账号)。 */
    private static final List<String> DEMO_USERNAMES =
            List.of("student01", "student02", "student03", "student04");

    /** 评估报告输出位置(surefire 工作目录 = 仓库根)。 */
    private static final Path REPORT_PATH = Paths.get("docs", "pipeline", "eval-report.md");

    // ------------------------------------------------------------ 数据快照 record

    /** 已发布岗位(评估候选域)。 */
    private record PublishedJob(long jobId, String title, long categoryId) {
    }

    /** 演示学生快照(users / students / career_preferences / student_skills 运行时取数)。 */
    private record DemoStudent(long userId, String username, Role role, String realName,
                               long studentId, Long preferredCategoryId, List<String> skillNames) {
    }

    /** 一组排序的 P@3 / P@5 / MRR。 */
    private record Metrics(double pAt3, double pAt5, double mrr) {
    }

    /** 基线排序条目:岗位 id + 必需技能名命中数。 */
    private record BaselineEntry(long jobId, int requiredSkillHits) {
    }

    /** 报告行:单个学生的引擎与基线指标。 */
    private record EvalRow(String username, String realName, String categoryName,
                           int skillCount, int relevantCount, Metrics engine, Metrics baseline,
                           List<String> engineTopThree, List<String> baselineTopThree) {
    }

    // ------------------------------------------------------------ 评估主流程

    @Test
    @DisplayName("EV-01:种子数据上引擎 vs 关键词基线的 P@3 / P@5 / MRR,写出 eval-report.md")
    void evaluateEngineAgainstKeywordBaseline() throws IOException {
        DbFixture.ensureReady();

        // ---- 数据范围:PUBLISHED 岗位恰 10 个(J01-J10;J11/J12 DRAFT、J13 ARCHIVED 不参评)
        int publishedCount = DbFixture.count("jobs", "WHERE status = 'PUBLISHED'");
        assertEquals(10, publishedCount,
                "种子岗位 J01-J10 应恰有 10 个 PUBLISHED(评估数据范围)");

        List<PublishedJob> publishedJobs = query(
                "SELECT id, title, category_id FROM jobs WHERE status = 'PUBLISHED' ORDER BY id",
                rs -> new PublishedJob(rs.getLong(1), rs.getString(2), rs.getLong(3)));
        assertEquals(publishedCount, publishedJobs.size(), "岗位快照与 PUBLISHED 计数一致");
        Set<Long> publishedIds = publishedJobs.stream()
                .map(PublishedJob::jobId).collect(Collectors.toSet());
        Map<Long, PublishedJob> publishedById = publishedJobs.stream()
                .collect(Collectors.toMap(PublishedJob::jobId, job -> job));

        Map<Long, String> categoryNames = query(
                "SELECT id, name FROM job_categories ORDER BY id",
                rs -> Map.entry(rs.getLong(1), rs.getString(2)))
                .stream().collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));

        // 基线素材:每个 PUBLISHED 岗位的 REQUIRED 技能名(job_skills.importance='REQUIRED')。
        Map<Long, List<String>> requiredSkillNames = query(
                "SELECT js.job_id, k.name FROM job_skills js"
                        + " JOIN skills k ON js.skill_id = k.id"
                        + " JOIN jobs j ON js.job_id = j.id"
                        + " WHERE js.importance = 'REQUIRED' AND j.status = 'PUBLISHED'"
                        + " ORDER BY js.job_id, k.name",
                rs -> Map.entry(rs.getLong(1), rs.getString(2)))
                .stream()
                .collect(Collectors.groupingBy(Map.Entry::getKey,
                        Collectors.mapping(Map.Entry::getValue, Collectors.toList())));

        // ---- 参评学生:四名演示账号(会话以库内真实 users 行构建)
        List<DemoStudent> demoStudents = loadDemoStudents();
        assertEquals(DEMO_USERNAMES.size(), demoStudents.size(),
                "四个演示账号都应有 users + students 行");
        for (DemoStudent demo : demoStudents) {
            assertEquals(Role.STUDENT, demo.role(),
                    "演示学生角色应为 STUDENT: " + demo.username());
        }
        List<DemoStudent> included = demoStudents.stream()
                .filter(d -> d.preferredCategoryId() != null && !d.skillNames().isEmpty())
                .toList();
        List<DemoStudent> excluded = demoStudents.stream()
                .filter(d -> d.preferredCategoryId() == null || d.skillNames().isEmpty())
                .toList();
        assertFalse(included.isEmpty(), "至少一名演示学生满足参评条件(有偏好 + 有技能)");
        assertEquals(DEMO_USERNAMES.size(), included.size(),
                "种子四名演示学生均应参评(均已填期望类别且拥有技能)");

        // ---- 逐学生:引擎 generate + 关键词基线,各算 P@3 / P@5 / MRR
        RecommendationService service = recommendationService();
        List<EvalRow> rows = new ArrayList<>();
        for (DemoStudent demo : included) {
            Session session = new Session(demo.userId(), demo.username(),
                    demo.role(), demo.realName());
            // EV-01 是 v2.0 口径的评估,显式指定版本,不随配置默认值漂移
            GenerationResult generation = service.generate(session, demo.studentId(), "2.0");
            assertEquals(publishedCount, generation.candidateCount(),
                    demo.username() + " 候选数应为全部 PUBLISHED 岗位");
            assertEquals(publishedCount, generation.results().size(),
                    demo.username() + " top_n=20 应被候选数截断,返回全部 "
                            + publishedCount + " 个结果");

            // 引擎排序:generate 返回结果即引擎排序(total_score ↓,confidence ↓ …)。
            List<Long> engineOrder = generation.results().stream()
                    .map(MatchDetail::jobId).toList();
            assertTrue(publishedIds.containsAll(engineOrder),
                    demo.username() + " 引擎结果必须来自 PUBLISHED 候选域");

            // 基线排序:必需技能名命中数 ↓,job id ↑。
            List<BaselineEntry> baselineOrder = baselineOrdering(
                    publishedJobs, requiredSkillNames, Set.copyOf(demo.skillNames()));
            assertEquals(publishedCount, baselineOrder.size(),
                    demo.username() + " 基线应覆盖全部 PUBLISHED 岗位");
            assertEquals(publishedIds, baselineOrder.stream()
                            .map(BaselineEntry::jobId).collect(Collectors.toSet()),
                    demo.username() + " 基线排序应恰含每个 PUBLISHED 岗位一次");

            // ground truth:期望类别一致的 PUBLISHED 岗位为相关。
            Set<Long> relevantIds = publishedJobs.stream()
                    .filter(job -> demo.preferredCategoryId() != null
                            && job.categoryId() == demo.preferredCategoryId())
                    .map(PublishedJob::jobId).collect(Collectors.toSet());
            assertFalse(relevantIds.isEmpty(), demo.username()
                    + " 的期望类别在 PUBLISHED 岗位中至少有一个(种子数据保证)");

            Metrics engine = metricsOf(engineOrder, relevantIds);
            Metrics baseline = metricsOf(
                    baselineOrder.stream().map(BaselineEntry::jobId).toList(), relevantIds);
            assertWithinUnitInterval(engine.pAt3(), demo.username() + " 引擎 P@3");
            assertWithinUnitInterval(engine.pAt5(), demo.username() + " 引擎 P@5");
            assertWithinUnitInterval(engine.mrr(), demo.username() + " 引擎 MRR");
            assertWithinUnitInterval(baseline.pAt3(), demo.username() + " 基线 P@3");
            assertWithinUnitInterval(baseline.pAt5(), demo.username() + " 基线 P@5");
            assertWithinUnitInterval(baseline.mrr(), demo.username() + " 基线 MRR");

            List<String> engineTopThree = new ArrayList<>();
            for (int i = 0; i < Math.min(3, generation.results().size()); i++) {
                MatchDetail detail = generation.results().get(i);
                engineTopThree.add(String.format(Locale.ROOT, "J%02d %s(总分 %s)",
                        detail.jobId(), detail.jobTitle(), detail.totalScore().toPlainString()));
            }
            List<String> baselineTopThree = new ArrayList<>();
            for (int i = 0; i < Math.min(3, baselineOrder.size()); i++) {
                BaselineEntry entry = baselineOrder.get(i);
                PublishedJob job = publishedById.get(entry.jobId());
                baselineTopThree.add(String.format(Locale.ROOT, "J%02d %s(必需命中 %d)",
                        entry.jobId(), job.title(), entry.requiredSkillHits()));
            }

            rows.add(new EvalRow(demo.username(), demo.realName(),
                    categoryNames.getOrDefault(demo.preferredCategoryId(),
                            "未知类别(" + demo.preferredCategoryId() + ")"),
                    demo.skillNames().size(), relevantIds.size(), engine, baseline,
                    engineTopThree, baselineTopThree));
        }

        // ---- 写出报告并断言落盘
        String report = buildReport(LocalDate.now(), publishedCount, rows, excluded);
        Files.createDirectories(REPORT_PATH.getParent());
        Files.writeString(REPORT_PATH, report, StandardCharsets.UTF_8);
        assertTrue(Files.exists(REPORT_PATH),
                "评估报告应写入 docs/pipeline/eval-report.md(surefire 工作目录 = 仓库根)");
        assertTrue(Files.size(REPORT_PATH) > 0, "评估报告应非空(写入失败则测试失败)");
    }

    // ------------------------------------------------------------ 取数

    /** 取四名演示学生(users + students + career_preferences + student_skills)。 */
    private static List<DemoStudent> loadDemoStudents() {
        String usernamePlaceholders =
                String.join(",", Collections.nCopies(DEMO_USERNAMES.size(), "?"));
        List<DemoStudent> partial = query(
                "SELECT u.id AS user_id, u.username, u.role, u.real_name,"
                        + " s.id AS student_id, cp.preferred_category_id"
                        + " FROM users u JOIN students s ON s.user_id = u.id"
                        + " LEFT JOIN career_preferences cp ON cp.student_id = s.id"
                        + " WHERE u.username IN (" + usernamePlaceholders + ")"
                        + " ORDER BY u.username",
                rs -> {
                    long rawCategoryId = rs.getLong("preferred_category_id");
                    return new DemoStudent(rs.getLong("user_id"), rs.getString("username"),
                            Role.valueOf(rs.getString("role")), rs.getString("real_name"),
                            rs.getLong("student_id"), rs.wasNull() ? null : rawCategoryId,
                            List.of());
                },
                DEMO_USERNAMES.toArray());
        if (partial.isEmpty()) {
            return List.of();
        }

        Map<Long, List<String>> skillsByStudent = query(
                "SELECT ss.student_id, k.name FROM student_skills ss"
                        + " JOIN skills k ON ss.skill_id = k.id"
                        + " WHERE ss.student_id IN (" + String.join(",",
                        Collections.nCopies(partial.size(), "?")) + ")"
                        + " ORDER BY ss.student_id, k.name",
                rs -> Map.entry(rs.getLong(1), rs.getString(2)),
                partial.stream().map(DemoStudent::studentId).toArray())
                .stream()
                .collect(Collectors.groupingBy(Map.Entry::getKey,
                        Collectors.mapping(Map.Entry::getValue, Collectors.toList())));

        return partial.stream()
                .map(d -> new DemoStudent(d.userId(), d.username(), d.role(), d.realName(),
                        d.studentId(), d.preferredCategoryId(),
                        skillsByStudent.getOrDefault(d.studentId(), List.of())))
                .toList();
    }

    /** 守门后执行只评选义查询,逐行映射(sql 只读评估查询)。 */
    private static <T> List<T> query(String sql, RowMapper<T> mapper, Object... params) {
        return DbFixture.manager().withConn(conn -> {
            DbFixture.guard(conn);
            List<T> rows = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                for (int i = 0; i < params.length; i++) {
                    ps.setObject(i + 1, params[i]);
                }
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        rows.add(mapper.map(rs));
                    }
                }
            }
            return rows;
        });
    }

    @FunctionalInterface
    private interface RowMapper<T> {
        T map(ResultSet rs) throws SQLException;
    }

    // ------------------------------------------------------------ 指标与基线

    /** 基线排序:必需技能名命中数降序,job id 升序(哑基线,不使用等级/权重)。 */
    private static List<BaselineEntry> baselineOrdering(List<PublishedJob> publishedJobs,
            Map<Long, List<String>> requiredSkillNames, Set<String> studentSkillNames) {
        record Scored(long jobId, String title, int hits) {
        }
        List<Scored> scored = new ArrayList<>();
        for (PublishedJob job : publishedJobs) {
            int hits = 0;
            for (String requiredName : requiredSkillNames.getOrDefault(job.jobId(), List.of())) {
                if (studentSkillNames.contains(requiredName)) {
                    hits++;
                }
            }
            scored.add(new Scored(job.jobId(), job.title(), hits));
        }
        scored.sort(Comparator.comparingInt(Scored::hits).reversed()
                .thenComparingLong(Scored::jobId));
        return scored.stream()
                .map(s -> new BaselineEntry(s.jobId(), s.hits()))
                .toList();
    }

    /** 对一份排序计算 P@3 / P@5 / MRR(分母 min(K, n),MRR 无相关记 0)。 */
    private static Metrics metricsOf(List<Long> rankedJobIds, Set<Long> relevantJobIds) {
        int n = rankedJobIds.size();
        if (n == 0) {
            return new Metrics(0.0, 0.0, 0.0);
        }
        int relevantAtThree = countRelevantInPrefix(rankedJobIds, relevantJobIds, Math.min(3, n));
        int relevantAtFive = countRelevantInPrefix(rankedJobIds, relevantJobIds, Math.min(5, n));
        return new Metrics((double) relevantAtThree / Math.min(3, n),
                (double) relevantAtFive / Math.min(5, n),
                reciprocalRank(rankedJobIds, relevantJobIds));
    }

    private static int countRelevantInPrefix(List<Long> rankedJobIds,
            Set<Long> relevantJobIds, int prefixLength) {
        int count = 0;
        for (int i = 0; i < prefixLength; i++) {
            if (relevantJobIds.contains(rankedJobIds.get(i))) {
                count++;
            }
        }
        return count;
    }

    private static double reciprocalRank(List<Long> rankedJobIds, Set<Long> relevantJobIds) {
        for (int i = 0; i < rankedJobIds.size(); i++) {
            if (relevantJobIds.contains(rankedJobIds.get(i))) {
                return 1.0 / (i + 1);
            }
        }
        return 0.0;
    }

    /** 规格断言:指标 ∈ [0, 1](不设硬性质量阈值,不做引擎与基线比较)。 */
    private static void assertWithinUnitInterval(double value, String label) {
        assertFalse(Double.isNaN(value), label + " 不应为 NaN");
        assertTrue(value >= 0.0 && value <= 1.0,
                label + " 应落 [0, 1] 区间,实际 " + value);
    }

    // ------------------------------------------------------------ 报告

    private static String buildReport(LocalDate date, int publishedCount,
            List<EvalRow> rows, List<DemoStudent> excluded) {
        double engineAvgPAt3 = rows.stream().mapToDouble(r -> r.engine().pAt3()).average().orElse(0.0);
        double engineAvgPAt5 = rows.stream().mapToDouble(r -> r.engine().pAt5()).average().orElse(0.0);
        double engineAvgMrr = rows.stream().mapToDouble(r -> r.engine().mrr()).average().orElse(0.0);
        double baselineAvgPAt3 = rows.stream().mapToDouble(r -> r.baseline().pAt3()).average().orElse(0.0);
        double baselineAvgPAt5 = rows.stream().mapToDouble(r -> r.baseline().pAt5()).average().orElse(0.0);
        double baselineAvgMrr = rows.stream().mapToDouble(r -> r.baseline().mrr()).average().orElse(0.0);

        StringBuilder md = new StringBuilder();
        md.append("# EV-01 推荐引擎评估报告\n\n");
        md.append("- 评估日期:").append(date).append('\n');
        md.append("- 评估脚本:`src/test/java/com/dgut/skillmatch/eval/Ev01EvaluationTest.java`")
                .append("(运行 `mvn -B test -Dtest=Ev01EvaluationTest`;每次运行覆盖本文件)\n");
        md.append("- 数据范围:skillmatch_test 库(127.0.0.1:3307,DbFixture 夹具)种子演示数据;")
                .append("参评学生 ").append(rows.size()).append(" 名(见下表),")
                .append("PUBLISHED 岗位 ").append(publishedCount)
                .append(" 个(J01-J10;J11/J12 为 DRAFT、J13 为 ARCHIVED,均不参评)。\n");
        md.append("- 评估动作:每名参评学生以本人会话调用一次 `RecommendationService.generate`,")
                .append("为演示学生新增推荐运行(recommendation_runs / match_results 行,预期写入、不清理);")
                .append("其余种子数据只读。\n\n");

        md.append("## 参评学生(纳入 / 排除)\n\n");
        md.append("纳入条件:同时拥有 `career_preferences` 行(`preferred_category_id` 非空)")
                .append("与至少一条 `student_skills` 记录。\n\n");
        md.append("| 用户名 | 姓名 | 期望类别 | 技能数 | 纳入 |\n");
        md.append("|---|---|---|---|---|\n");
        for (EvalRow row : rows) {
            md.append("| ").append(row.username()).append(" | ").append(row.realName())
                    .append(" | ").append(row.categoryName())
                    .append(" | ").append(row.skillCount()).append(" | 是 |\n");
        }
        if (excluded.isEmpty()) {
            md.append("\n排除:无 —— 种子四名演示学生均满足纳入条件(均已填期望类别且拥有技能)。\n");
        } else {
            md.append("\n排除(不满足纳入条件,故未参评):\n\n");
            for (DemoStudent demo : excluded) {
                List<String> reasons = new ArrayList<>();
                if (demo.preferredCategoryId() == null) {
                    reasons.add("无期望类别(career_preferences.preferred_category_id 为空)");
                }
                if (demo.skillNames().isEmpty()) {
                    reasons.add("无 student_skills 技能");
                }
                md.append("- ").append(demo.username()).append("(").append(demo.realName())
                        .append("):").append(String.join("、", reasons)).append('\n');
            }
        }
        md.append('\n');

        md.append("## 相关性定义(Ground Truth)\n\n");
        md.append("一个 PUBLISHED 岗位对学生「相关」⟺ `jobs.category_id` = 该学生")
                .append(" `career_preferences.preferred_category_id`(两列均为 BIGINT,")
                .append("指向 `job_categories.id`)。每名学生相关岗位数见每学生指标表。\n\n");

        md.append("## 基线定义(关键词匹配)\n\n");
        md.append("score(job) = 该岗位 `job_skills` 中 `importance='REQUIRED'` 的技能名")
                .append("(`skills.name`)与学生 `student_skills` 技能名(同取 `skills.name`)")
                .append("精确相等的个数(字符串全等,不做分词/大小写归一);")
                .append("全部 PUBLISHED 岗位按 score 降序、job id 升序排序后计算同一组指标。\n\n");

        md.append("## 指标公式\n\n");
        md.append("- P@K = 前 K 个结果中相关岗位数 ÷ K;结果不足 K 个时,分母取实际结果数 min(K, n)。");
        md.append("本轮每名学生引擎返回 n = ").append(publishedCount)
                .append(" 个结果(top_n=20 被候选数截断),故 P@3 / P@5 分母分别为 3 / 5。\n");
        md.append("- MRR = 第一个相关结果名次的倒数(名次从 1 起);无相关结果记 0。\n");
        md.append("- 断言口径:不设硬性质量阈值,仅要求每个指标落 [0, 1](fail-not-skip)。\n\n");

        md.append("## 每学生指标\n\n");
        md.append("| 用户名 | 姓名 | 期望类别 | 相关岗位数 | 引擎 P@3 | 引擎 P@5 | 引擎 MRR |")
                .append(" 基线 P@3 | 基线 P@5 | 基线 MRR |\n");
        md.append("|---|---|---|---|---|---|---|---|---|---|\n");
        for (EvalRow row : rows) {
            md.append("| ").append(row.username())
                    .append(" | ").append(row.realName())
                    .append(" | ").append(row.categoryName())
                    .append(" | ").append(row.relevantCount())
                    .append(" | ").append(fmt(row.engine().pAt3()))
                    .append(" | ").append(fmt(row.engine().pAt5()))
                    .append(" | ").append(fmt(row.engine().mrr()))
                    .append(" | ").append(fmt(row.baseline().pAt3()))
                    .append(" | ").append(fmt(row.baseline().pAt5()))
                    .append(" | ").append(fmt(row.baseline().mrr()))
                    .append(" |\n");
        }
        md.append('\n');

        md.append("## 每学生 Top-3 明细\n\n");
        for (EvalRow row : rows) {
            md.append("- ").append(row.username()).append("(").append(row.realName())
                    .append("):\n");
            md.append("  - 引擎:").append(String.join("、", row.engineTopThree())).append('\n');
            md.append("  - 基线:").append(String.join("、", row.baselineTopThree())).append('\n');
        }
        md.append('\n');

        md.append("## 汇总平均(全体参评学生)\n\n");
        md.append("| 组别 | 平均 P@3 | 平均 P@5 | 平均 MRR |\n");
        md.append("|---|---|---|---|\n");
        md.append("| 引擎 | ").append(fmt(engineAvgPAt3)).append(" | ")
                .append(fmt(engineAvgPAt5)).append(" | ").append(fmt(engineAvgMrr))
                .append(" |\n");
        md.append("| 基线 | ").append(fmt(baselineAvgPAt3)).append(" | ")
                .append(fmt(baselineAvgPAt5)).append(" | ").append(fmt(baselineAvgMrr))
                .append(" |\n\n");
        md.append("> 说明:数字由评估测试运行时实测生成;按规格不设质量阈值,不比较引擎与基线优劣。\n");
        return md.toString();
    }

    /** 保留三位小数的数字文本。 */
    private static String fmt(double value) {
        return String.format(Locale.ROOT, "%.3f", value);
    }

    // ------------------------------------------------------------ 装配(与 AccessServiceAdditionalCasesTest 同一模板)

    private static RecommendationService recommendationService() {
        ConnectionManager m = DbFixture.manager();
        return new RecommendationService(accessService(), new TransactionManager(m),
                AppConfig.load(), new StudentDao(m), new MajorDao(m),
                new StudentSkillDao(m), new ProjectDao(m), new ExperienceDao(m),
                new CertificateDao(m), new CareerPreferenceDao(m), new JobDao(m),
                new JobSkillDao(m), new JobMajorDao(m), new JobCategoryDao(m),
                new RecommendationRunDao(m), new MatchResultDao(m), new AuditLogDao(m));
    }

    private static AccessService accessService() {
        ConnectionManager m = DbFixture.manager();
        return new AccessService(new UserDao(m), new StudentDao(m));
    }
}