package com.dgut.skillmatch.eval;

import com.dgut.skillmatch.DbFixture;
import com.dgut.skillmatch.model.Job;
import com.dgut.skillmatch.model.JobSkill;
import com.dgut.skillmatch.model.StudentSkill;
import com.dgut.skillmatch.recommendation.EvidenceRanker;
import com.dgut.skillmatch.recommendation.EvidenceRanker.Assessment;
import com.dgut.skillmatch.recommendation.EvidenceRanker.Opening;
import com.dgut.skillmatch.recommendation.EvidenceTrial;
import com.dgut.skillmatch.repository.JobDao;
import com.dgut.skillmatch.repository.JobSkillDao;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.dgut.skillmatch.model.RequirementType.REQUIRED;
import static java.util.stream.Collectors.*;
import static org.junit.jupiter.api.Assertions.*;

/** 完整种子岗位 + 合成自评遮蔽场景。这里只测可评分覆盖，不能用来推断排序或就业结果。 */
class EvidenceTrialEvaluationTest {
    @Test
    void exhaustSparseScenariosAndReplayUnmaskedEv02() {
        DbFixture.ensureReady();
        var db = DbFixture.manager();
        var jobs = new JobDao(db).listPublishedForMatching();
        assertEquals(10, jobs.size());
        var skills = new JobSkillDao(db).listByJobIds(jobs.stream().map(Job::id).toList())
                .stream().collect(groupingBy(JobSkill::jobId));
        var slate = jobs.stream().map(job -> new Opening(job.id(), job.title(), job.companyName(),
                skills.getOrDefault(job.id(), List.of()))).toList();
        var vocabulary = required(slate).stream().flatMap(Set::stream).distinct().sorted().toList();
        var sparse = new Totals();
        for (var subset : subsets(vocabulary)) {
            sparse.measure(slate, fill(Map.of(), subset));
        }
        int n = vocabulary.size();
        assertEquals(1 + n + n * (n - 1) / 2, sparse.profiles);
        sparse.report("sparse");
        var ev02 = new Totals();
        for (var sample : Ev02EvaluationTest.annotatedSamples()) {
            ev02.measure(slate, sample.profile().skills().stream()
                    .collect(toMap(StudentSkill::skillId, StudentSkill::level)));
        }
        assertEquals(5, ev02.profiles);
        assertEquals(24, ev02.before);
        ev02.report("EV-02");
    }

    private static List<Set<Long>> required(List<Opening> jobs) {
        return jobs.stream().map(job -> job.skills().stream().filter(s -> s.importance() == REQUIRED)
                .map(JobSkill::skillId).collect(toSet())).toList();
    }

    /** 从少到多、同长度按 ID 升序。每种组合独立判门槛，完全不使用试算优化公式。 */
    private static List<List<Long>> subsets(List<Long> candidates) {
        List<List<Long>> plans = new ArrayList<>();
        plans.add(List.of());
        for (long id : candidates) {
            plans.add(List.of(id));
        }
        for (int i = 0; i < candidates.size(); i++) {
            for (int j = i + 1; j < candidates.size(); j++) {
                plans.add(List.of(candidates.get(i), candidates.get(j)));
            }
        }
        return plans;
    }

    private static List<Long> exhaustive(List<Set<Long>> requirements, Set<Long> known) {
        var available = requirements.stream().flatMap(Set::stream)
                .filter(id -> !known.contains(id)).distinct().sorted().toList();
        int best = -1;
        List<Long> answer = List.of();
        for (var plan : subsets(available)) {
            int scoreable = 0;
            for (var required : requirements) {
                int answered = 0;
                for (var id : required) {
                    if (known.contains(id) || plan.contains(id)) {
                        answered++;
                    }
                }
                if (!required.isEmpty() && answered * 2 >= required.size()) {
                    scoreable++;
                }
            }
            if (scoreable > best) {
                answer = plan;
                best = scoreable;
            }
        }
        return answer;
    }

    private static List<Long> frequent(List<Assessment> rows) {
        var counts = rows.stream().filter(a -> a.range().isEmpty()).flatMap(row -> row.checks().stream())
                .filter(c -> c.level() == null && c.requirement().importance() == REQUIRED)
                .collect(groupingBy(c -> c.requirement().skillId(), counting()));
        return counts.keySet().stream().sorted(Comparator.<Long>comparingLong(counts::get)
                .reversed().thenComparingLong(Long::longValue)).limit(2).toList();
    }

    private static Map<Long, Integer> fill(Map<Long, Integer> levels, List<Long> chosen) {
        var result = new HashMap<>(levels);
        chosen.forEach(id -> result.putIfAbsent(id, 1 + (int) (id % 5)));
        return result;
    }

    private static Set<Long> scored(List<Assessment> rows) {
        return rows.stream().filter(a -> a.range().isPresent())
                .map(a -> a.opening().jobId()).collect(toSet());
    }

    private static final class Totals {
        int profiles, pairs, before, frequency, guided, better, questions;

        void measure(List<Opening> jobs, Map<Long, Integer> levels) {
            var rows = EvidenceRanker.rank(levels, jobs);
            var trial = EvidenceTrial.from(rows);
            var chosen = trial.prompts().stream().map(EvidenceTrial.Prompt::id).toList();
            assertEquals(exhaustive(required(jobs), levels.keySet()), chosen);
            var reversed = EvidenceTrial.from(rows.reversed());
            assertEquals(trial.prompts(), reversed.prompts());
            assertEquals(trial.targets(), reversed.targets());
            var oldIds = scored(rows);
            var controlIds = scored(EvidenceRanker.rank(fill(levels, frequent(rows)), jobs));
            var actual = trial.preview(fill(Map.of(), chosen));
            assertEquals(EvidenceRanker.rank(fill(levels, chosen), jobs), actual);
            assertEquals(jobs.size(), actual.size());
            assertEquals(jobs.stream().map(Opening::jobId).collect(toSet()),
                    actual.stream().map(a -> a.opening().jobId()).collect(toSet()));
            var newIds = scored(actual);
            assertTrue(newIds.containsAll(oldIds));
            assertTrue(newIds.size() >= controlIds.size());
            assertEquals(newIds.stream().filter(id -> !oldIds.contains(id)).sorted().toList(), trial.targets());
            assertEquals(rows, trial.preview(Map.of()));
            profiles++;
            pairs += jobs.size();
            before += oldIds.size();
            frequency += controlIds.size();
            guided += newIds.size();
            better += newIds.size() > controlIds.size() ? 1 : 0;
            questions += chosen.size();
        }

        void report(String segment) {
            System.out.printf("[E1-TRIAL] %s profiles=%d retained=%d before=%d frequent=%d guided=%d "
                            + "abstained=%d better=%d equal=%d answers=%d%n", segment, profiles, pairs,
                    before, frequency, guided, pairs - guided, better, profiles - better, questions);
        }
    }
}
