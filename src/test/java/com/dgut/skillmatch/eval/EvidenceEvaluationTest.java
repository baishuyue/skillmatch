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
import com.dgut.skillmatch.model.StudentSkill;
import com.dgut.skillmatch.recommendation.EvidenceRanker;
import com.dgut.skillmatch.recommendation.GraphMatchEngine;
import com.dgut.skillmatch.recommendation.JobRequirement;
import com.dgut.skillmatch.recommendation.MatchComparator;
import com.dgut.skillmatch.repository.JobCategoryDao;
import com.dgut.skillmatch.repository.JobDao;
import com.dgut.skillmatch.repository.JobMajorDao;
import com.dgut.skillmatch.repository.JobSkillDao;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.ToDoubleFunction;

import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.toMap;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 仅报告 EV-02 描述性结果，不能据此晋级。先排全量，再看标签，拒评项也保留在尾部。 */
class EvidenceEvaluationTest {
    @Test
    void compareE1WithConfiguredV3OnSamePublishedSlate() {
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
        var openings = requirements.stream().map(r -> new EvidenceRanker.Opening(
                r.job().id(), r.job().title(), r.job().companyName(), r.skills())).toList();

        var samples = Ev02EvaluationTest.annotatedSamples();
        assertEquals(5, samples.size());
        var baseline = new ArrayList<Metrics>();
        var challenger = new ArrayList<Metrics>();
        long totalScored = 0;
        for (var sample : samples) {
            var profile = sample.profile();
            var prepared = v3.prepare(profile);
            var rankedV3 = requirements.stream().map(r -> prepared.compute(0, profile.student().id(), r))
                    .sorted(byScore).map(MatchResult::jobId).toList();
            var levels = profile.skills().stream().collect(toMap(StudentSkill::skillId, StudentSkill::level));
            var ranked = EvidenceRanker.rank(levels, openings);
            var rankedE1 = ranked.stream().map(r -> r.opening().jobId()).toList();
            for (var order : List.of(rankedV3, rankedE1)) {
                assertEquals(ids.size(), order.size());
                assertEquals(Set.copyOf(ids), Set.copyOf(order));
            }
            var before = project(rankedV3, sample.labels());
            var after = project(rankedE1, sample.labels());
            baseline.add(before);
            challenger.add(after);
            long scored = ranked.stream().filter(r -> r.range().isPresent()).count();
            totalScored += scored;
            System.out.printf(Locale.ROOT, "[E1] %s skills=%d scored=%d/%d v3=%s %s E1=%s %s%n",
                    sample.tag(), levels.size(), scored, ids.size(), rankedV3, before, rankedE1, after);
        }
        System.out.printf(Locale.ROOT, "[E1] retained=50/50 scored=%d/50 v3=%s E1=%s%n",
                totalScored, Metrics.mean(baseline), Metrics.mean(challenger));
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
