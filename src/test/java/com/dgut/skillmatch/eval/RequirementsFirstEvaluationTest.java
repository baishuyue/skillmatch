package com.dgut.skillmatch.eval;

import com.dgut.skillmatch.DbFixture;
import com.dgut.skillmatch.config.AppConfig;
import com.dgut.skillmatch.graph.GraphLoader;
import com.dgut.skillmatch.ltr.ModelEvaluator;
import com.dgut.skillmatch.model.Job;
import com.dgut.skillmatch.model.JobCategory;
import com.dgut.skillmatch.model.JobMajor;
import com.dgut.skillmatch.model.JobSkill;
import com.dgut.skillmatch.model.MatchResult;
import com.dgut.skillmatch.model.Student;
import com.dgut.skillmatch.model.EducationLevel;
import com.dgut.skillmatch.model.RequirementType;
import com.dgut.skillmatch.recommendation.StudentProfile;
import com.dgut.skillmatch.recommendation.RequirementAudit;
import com.dgut.skillmatch.recommendation.GraphMatchEngine;
import com.dgut.skillmatch.recommendation.JobRequirement;
import com.dgut.skillmatch.recommendation.MatchComparator;
import com.dgut.skillmatch.repository.JobCategoryDao;
import com.dgut.skillmatch.repository.JobDao;
import com.dgut.skillmatch.repository.JobMajorDao;
import com.dgut.skillmatch.repository.JobSkillDao;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.ToDoubleFunction;

import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.toMap;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 按 docs/requirements-first-protocol.md 事前协议，独立计算明确冲突与完整核对数。 */
class RequirementsFirstEvaluationTest {
    @Test
    void checkSameSlateAndReportConstraintChanges() {
        DbFixture.ensureReady();
        var db = DbFixture.manager();
        var config = AppConfig.load();
        assertEquals("3.0", config.algorithmVersion());
        var graph = GraphLoader.load(db);
        assertTrue(config.graphEnabled() && graph.ready(), "不得用回退版本冒充 v3");
        var v3 = new GraphMatchEngine(graph, config.pprDamping(), config.pprMaxIterations(),
                config.pprTolerance(), config.graphWeight(), Map.of(), Map.of());
        var jobs = new JobDao(db).listPublishedForMatching();
        var ids = jobs.stream().map(Job::id).toList();
        assertEquals(10, ids.size());
        var categories = new JobCategoryDao(db).list().stream()
                .collect(toMap(JobCategory::id, JobCategory::name));
        var skills = new JobSkillDao(db).listByJobIds(ids).stream().collect(groupingBy(JobSkill::jobId));
        var majors = new JobMajorDao(db).listByJobIds(ids).stream().collect(groupingBy(JobMajor::jobId));
        var requirements = jobs.stream().map(j -> new JobRequirement(j,
                categories.getOrDefault(j.categoryId(), ""), skills.getOrDefault(j.id(), List.of()),
                majors.getOrDefault(j.id(), List.of()))).toList();
        var byScore = MatchComparator.byScore(MatchComparator.publishedAtOf(jobs));
        var beforeMetrics = new ArrayList<Metrics>();
        var afterMetrics = new ArrayList<Metrics>();
        long conflictsBefore = 0, conflictsAfter = 0, provenBefore = 0, provenAfter = 0;
        int fewer = 0, cases = 0;
        var intent = new IntentShortlistReplay();
        for (var sample : Ev02EvaluationTest.annotatedSamples()) {
            var baseline = order(v3, sample.profile(), requirements, byScore);
            var alternate = reordered(sample.profile(), requirements, baseline);
            beforeMetrics.add(project(baseline, sample.labels()));
            afterMetrics.add(project(alternate, sample.labels()));
            System.out.printf("[Q1] %s v3=%s view=%s%n", sample.tag(), baseline, alternate);
            for (var degree : EducationLevel.values()) {
                for (int year = 2022; year <= 2030; year++) {
                    cases++;
                    var p = withBackground(sample.profile(), degree, year);
                    var before = order(v3, p, requirements, byScore);
                    var after = reordered(p, requirements, before);
                    var conflicts = requirements.stream().filter(r -> conflicts(p, r)).map(r -> r.job().id()).toList();
                    var proven = requirements.stream().filter(r -> documented(p, r)).map(r -> r.job().id()).toList();
                    intent.check(p, requirements, before, after, conflicts, proven);
                    var c1 = before.stream().limit(3).filter(conflicts::contains).count();
                    var c2 = after.stream().limit(3).filter(conflicts::contains).count();
                    var d1 = before.stream().limit(3).filter(proven::contains).count();
                    var d2 = after.stream().limit(3).filter(proven::contains).count();
                    assertTrue(c2 <= c1 && d2 >= d1);
                    assertEquals(Math.max(0, 3 - (ids.size() - conflicts.size())), c2);
                    assertEquals(Math.min(3, proven.size()), d2);
                    if (c2 < c1) fewer++;
                    conflictsBefore += c1;
                    conflictsAfter += c2;
                    provenBefore += d1;
                    provenAfter += d2;
                }
            }
        }
        assertEquals(180, cases);
        intent.report(cases);
        System.out.printf("[Q1] EV-02 v3=%s view=%s%n", Metrics.mean(beforeMetrics), Metrics.mean(afterMetrics));
        System.out.printf("[Q1] cases=%d slots=%d conflicts=%d->%d verified=%d->%d fewer=%d%n",
                cases, cases * 3, conflictsBefore, conflictsAfter, provenBefore, provenAfter, fewer);
    }

    private static StudentProfile withBackground(StudentProfile p, EducationLevel degree, int year) {
        var s = p.student();
        var student = new Student(s.id(), s.userId(), s.studentNo(), s.name(), s.majorId(), s.grade(),
                degree, year, s.bio(), s.shareWithAdvisor());
        return new StudentProfile(student, p.major(), p.skills(), p.projects(), p.experiences(),
                p.certificates(), p.preference());
    }

    private static boolean conflicts(StudentProfile p, JobRequirement r) {
        var job = r.job();
        int year = p.student().graduationYear();
        return !p.student().educationLevel().meets(job.educationRequirement())
                || (job.graduationYearMin() != null && year < job.graduationYearMin())
                || (job.graduationYearMax() != null && year > job.graduationYearMax());
    }

    private static boolean documented(StudentProfile p, JobRequirement r) {
        var majors = r.majors().stream().filter(m -> m.requirementType() == RequirementType.REQUIRED).toList();
        return !conflicts(p, r) && !r.requiredSkills().isEmpty()
                && (majors.isEmpty() || majors.stream().anyMatch(m -> Long.valueOf(m.majorId()).equals(p.student().majorId())))
                && r.requiredSkills().stream().allMatch(s -> p.levelOf(s.skillId()) >= s.minLevel());
    }

    private static List<Long> order(GraphMatchEngine model, StudentProfile p, List<JobRequirement> jobs,
                                    Comparator<MatchResult> comparator) {
        var prepared = model.prepare(p);
        return jobs.stream().map(job -> prepared.compute(0, p.student().id(), job))
                .sorted(comparator).map(MatchResult::jobId).toList();
    }

    private static List<Long> reordered(StudentProfile p, List<JobRequirement> jobs, List<Long> order) {
        var checks = jobs.stream().collect(toMap(r -> r.job().id(), r -> RequirementAudit.capture(p, r)));
        var after = RequirementAudit.prioritize(order, checks::get);
        assertEquals(order.size(), after.size());
        assertEquals(Set.copyOf(order), Set.copyOf(after));
        return after;
    }

    private static Metrics project(List<Long> order, Map<Long, Integer> labels) {
        var observed = order.stream().filter(labels::containsKey).map(labels::get).toList();
        assertEquals(6, observed.size());
        var metrics = ModelEvaluator.rankingOfLabels(observed);
        long positives = observed.stream().filter(y -> y == 2).count();
        assertEquals(2, positives);
        long hits = observed.stream().limit(5).filter(y -> y == 2).count();
        return new Metrics(metrics.pAt3(), metrics.mrr(), metrics.ndcgAt5(), hits / (double) positives);
    }

    private record Metrics(double p3, double mrr, double ndcg5, double recall5) {
        static Metrics mean(List<Metrics> rows) {
            return new Metrics(avg(rows, Metrics::p3), avg(rows, Metrics::mrr),
                    avg(rows, Metrics::ndcg5), avg(rows, Metrics::recall5));
        }

        private static double avg(List<Metrics> rows, ToDoubleFunction<Metrics> field) {
            return rows.stream().mapToDouble(field).average().orElseThrow();
        }

        @Override
        public String toString() {
            return String.format(Locale.ROOT, "P@3=%.4f MRR=%.4f nDCG@5=%.4f Recall@5=%.4f",
                    p3, mrr, ndcg5, recall5);
        }
    }
}
