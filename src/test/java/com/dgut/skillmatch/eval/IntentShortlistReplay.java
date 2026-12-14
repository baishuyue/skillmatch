package com.dgut.skillmatch.eval;

import com.dgut.skillmatch.model.EmploymentType;
import com.dgut.skillmatch.model.Job;
import com.dgut.skillmatch.model.RemotePreference;
import com.dgut.skillmatch.recommendation.IntentShortlist;
import com.dgut.skillmatch.recommendation.JobRequirement;
import com.dgut.skillmatch.recommendation.RequirementAudit;
import com.dgut.skillmatch.recommendation.StudentProfile;
import com.dgut.skillmatch.recommendation.ShortlistNext;

import java.util.EnumMap;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import static java.util.stream.Collectors.toMap;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/** 在原 Q1 回放中复用同一批画像、岗位、独立条件判定和 v3 排名，不另采样。 */
final class IntentShortlistReplay {
    private final Counts v3 = new Counts();
    private final Counts q1 = new Counts();
    private final Counts i1 = new Counts();
    private final EnumMap<IntentShortlist.Band, Integer> bands = new EnumMap<>(IntentShortlist.Band.class);
    private final EnumMap<ShortlistNext.Kind, Integer> actions = new EnumMap<>(ShortlistNext.Kind.class);

    void check(StudentProfile p, List<JobRequirement> requirements, List<Long> original,
               List<Long> ordered, List<Long> conflicts, List<Long> documented) {
        var jobs = requirements.stream().collect(toMap(r -> r.job().id(), r -> r));
        var expected = original.stream().filter(documented::contains)
                .filter(id -> aligns(p, jobs.get(id).job())).toList();
        var groups = IntentShortlist.partition(original,
                id -> RequirementAudit.capture(p, jobs.get(id)),
                id -> IntentShortlist.capture(p, jobs.get(id)));
        assertEquals(expected, groups.focus());
        assertEquals(original.stream().filter(conflicts::contains).toList(), groups.conflict());
        var all = Stream.of(groups.focus(), groups.review(), groups.other(), groups.conflict())
                .flatMap(List::stream).toList();
        assertEquals(original.size(), all.size());
        assertEquals(Set.copyOf(original), Set.copyOf(all));
        var step = ShortlistNext.plan(original.stream().map(id -> new ShortlistNext.Row(
                RequirementAudit.capture(p, jobs.get(id)), IntentShortlist.capture(p, jobs.get(id)))).toList());
        assertEquals(expected.isEmpty(), step.isPresent());
        step.ifPresent(next -> {
            var band = !groups.review().isEmpty() ? IntentShortlist.Band.REVIEW
                    : !groups.other().isEmpty() ? IntentShortlist.Band.OTHER : IntentShortlist.Band.CONFLICT;
            var rows = switch (band) {
                case REVIEW -> groups.review();
                case OTHER -> groups.other();
                case CONFLICT -> groups.conflict();
                default -> throw new AssertionError("短名单已有结果");
            };
            assertEquals(band, next.band());
            assertEquals(rows.size(), next.groupSize());
            assertFalse(next.jobIds().isEmpty());
            assertEquals(rows.stream().filter(next.jobIds()::contains).toList(), next.jobIds());
            bands.merge(next.band(), 1, Integer::sum);
            actions.merge(next.kind(), 1, Integer::sum);
        });
        v3.add(original, expected, conflicts);
        q1.add(ordered, expected, conflicts);
        i1.add(groups.focus(), expected, conflicts);
    }

    /** 独立从原始夹具核对，不使用 I1 判定或分值。 */
    private static boolean aligns(StudentProfile p, Job job) {
        var pref = p.preference();
        if (pref == null || !Long.valueOf(job.categoryId()).equals(pref.preferredCategoryId())) return false;
        if (pref.preferredCity() != null && !pref.preferredCity().isBlank()
                && (job.city() == null || !pref.preferredCity().strip().equalsIgnoreCase(job.city().strip()))) {
            return false;
        }
        if (pref.salaryMin() != null || pref.salaryMax() != null) {
            if (pref.salaryMin() == null || pref.salaryMax() == null
                    || job.salaryMin() == null || job.salaryMax() == null
                    || Math.max(pref.salaryMin(), job.salaryMin()) > Math.min(pref.salaryMax(), job.salaryMax())) {
                return false;
            }
        }
        if (pref.employmentType() != null && pref.employmentType() != EmploymentType.BOTH
                && job.employmentType() != EmploymentType.BOTH && job.employmentType() != pref.employmentType()) {
            return false;
        }
        return pref.remotePreference() == null || pref.remotePreference() == RemotePreference.ANY
                || RemotePreference.fromWorkMode(job.workMode()) == pref.remotePreference();
    }

    void report(int cases) {
        v3.print("v3", cases);
        q1.print("Q1", cases);
        i1.print("I1", cases);
        System.out.printf("[I1] empty=%d groups=%s suggestions=%s%n", cases - i1.nonempty, bands, actions);
    }

    private static class Counts {
        private long shown, aligned, hardConflicts, nonempty;

        void add(List<Long> ranked, List<Long> expected, List<Long> conflicts) {
            var rows = ranked.stream().limit(3).toList();
            shown += rows.size();
            aligned += rows.stream().filter(expected::contains).count();
            hardConflicts += rows.stream().filter(conflicts::contains).count();
            if (!rows.isEmpty()) nonempty++;
        }

        void print(String view, int cases) {
            System.out.printf("[I1] %s aligned/shown=%s shown/slots=%d/%d hardConflicts=%d nonempty=%d/%d%n",
                    view, shown == 0 ? "N/A" : aligned + "/" + shown, shown, cases * 3, hardConflicts, nonempty, cases);
        }
    }
}
