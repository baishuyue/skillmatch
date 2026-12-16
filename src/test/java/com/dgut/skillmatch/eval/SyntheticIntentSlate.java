package com.dgut.skillmatch.eval;

import com.dgut.skillmatch.graph.RelationType;
import com.dgut.skillmatch.graph.SkillGraph;
import com.dgut.skillmatch.model.*;
import com.dgut.skillmatch.recommendation.GraphMatchEngine;
import com.dgut.skillmatch.recommendation.IntentShortlist;
import com.dgut.skillmatch.recommendation.JobRequirement;
import com.dgut.skillmatch.recommendation.MatchComparator;
import com.dgut.skillmatch.recommendation.RequirementAudit;
import com.dgut.skillmatch.recommendation.StudentProfile;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.dgut.skillmatch.model.RequirementType.PREFERRED;
import static com.dgut.skillmatch.model.RequirementType.REQUIRED;

/** Closed vocabulary of synthetic fixtures. Not an adapter for records from a service or a database. */
final class SyntheticIntentSlate {
    enum Offer {
        WRONG_YEAR(101), NO_CITY(102), OTHER_CITY(103), SQL_OPTIONAL(104), SQL_OPTIONAL_NEWER(105),
        OTHER_CITY_2(106), EXACT(107), REDIS_REQUIRED(108), LOW_JAVA(109), PARTIAL_PAY(110),
        NO_EMPLOYMENT(111), NO_REQUIRED(112), INVALID_WEIGHT(113), INVALID_ID(0);

        final long id;
        Offer(long id) { this.id = id; }

        private JobRequirement requirement() {
            String city = switch (this) {
                case NO_CITY -> null;
                case OTHER_CITY, OTHER_CITY_2 -> "广州";
                default -> "深圳";
            };
            var published = LocalDateTime.of(2026, 1, this == SQL_OPTIONAL_NEWER ? 2 : 1, 0, 0);
            var job = new Job(id, "测试开发实习", 9L, "合成单位", city, 6000,
                    this == PARTIAL_PAY ? null : 9000, EducationRequirement.BACHELOR,
                    2026, this == WRONG_YEAR ? 2026 : 2027, "", "",
                    this == NO_EMPLOYMENT ? null : EmploymentType.INTERNSHIP,
                    WorkMode.REMOTE, JobStatus.PUBLISHED, "SEED", published);
            var java = new JobSkill(id, 1, "Java", REQUIRED, this == LOW_JAVA ? 4 : 3,
                    this == INVALID_WEIGHT ? BigDecimal.TEN : BigDecimal.ONE);
            List<JobSkill> skills = switch (this) {
                case SQL_OPTIONAL, SQL_OPTIONAL_NEWER ->
                        List.of(java, new JobSkill(id, 3, "SQL", PREFERRED, 3, BigDecimal.ONE));
                case REDIS_REQUIRED -> List.of(java, new JobSkill(id, 2, "Redis", REQUIRED, 3, BigDecimal.ONE));
                case NO_REQUIRED -> List.of();
                default -> List.of(java);
            };
            return new JobRequirement(job, "测试开发", skills, List.of());
        }
    }

    enum Setup { STANDARD, NO_DIRECTION, GRAPH_NOT_READY }

    private final StudentProfile profile;
    private final List<JobRequirement> pool;
    private final SkillGraph graph;

    private SyntheticIntentSlate(Setup setup, Offer[] offers) {
        profile = new StudentProfile(new Student(1, 1, "", "", null, null, EducationLevel.BACHELOR,
                2027, null, false), null, List.of(new StudentSkill(1, 1, 3, "")),
                List.of(new Project(1, 1, "合成项目", "测试", "Redis", "缓存校验", null, null, null)),
                List.of(), List.of(), new CareerPreference(1, setup == Setup.NO_DIRECTION ? null : 9L,
                "深圳", 8000, 12000, EmploymentType.INTERNSHIP, RemotePreference.REMOTE, null));
        pool = Arrays.stream(offers).map(Offer::requirement).toList();
        graph = setup == Setup.GRAPH_NOT_READY ? SkillGraph.empty() : graph();
    }

    private static SkillGraph graph() {
        var builder = SkillGraph.builder().addSkill(1, "Java").addSkill(2, "Redis").addSkill(3, "SQL");
        for (int i = 4; i <= 20; i++) builder.addSkill(i, "模拟技能" + i);
        for (int i = 1; i <= 20; i++) {
            builder.addEdge(i, i % 20 + 1, i % 2 == 0 ? RelationType.PREREQUISITE : RelationType.RELATED, 1);
        }
        return builder.build();
    }

    /** Only this class may construct a ranked row. Even identical replays have different owners. */
    static final class Ranked {
        private final SyntheticIntentSlate owner;
        private final int rank;
        private final long jobId;
        private final RequirementAudit audit;
        private final IntentShortlist.Snapshot intent;

        private Ranked(SyntheticIntentSlate owner, int rank, long jobId, JobRequirement requirement) {
            this.owner = owner;
            this.rank = rank;
            this.jobId = jobId;
            this.audit = RequirementAudit.tryCapture(owner.profile, requirement).orElse(null);
            this.intent = IntentShortlist.capture(owner.profile, requirement);
        }

        boolean represents(Offer offer) { return jobId == offer.id; }
        IntentShortlist.Band classify() { return IntentShortlist.classify(audit, intent); }
    }

    record SyntheticSnapshot(SyntheticIntentSlate source, List<Ranked> ordered) {
        SyntheticSnapshot {
            if (ordered != null) ordered = ordered.stream().toList(); // Keep nulls detectable as invalid input.
        }

        boolean configured() {
            return source.profile.preference() != null && source.profile.preference().preferredCategoryId() != null;
        }

        boolean complete() {
            if (source == null || ordered == null || !source.graph.ready() || source.graph.fallbackReason() != null
                    || source.pool.size() != ordered.size()) return false;
            Set<Long> remaining = new HashSet<>();
            for (var requirement : source.pool) {
                long id = requirement.job().id();
                if (id <= 0 || !remaining.add(id)) return false;
            }
            int rank = 0;
            for (var row : ordered) {
                if (row == null || row.owner != source || row.rank != ++rank || !remaining.remove(row.jobId)
                        || row.audit == null || row.audit.jobId() != row.jobId
                        || row.intent == null || row.intent.jobId() != row.jobId) return false;
            }
            return remaining.isEmpty();
        }
    }

    static SyntheticSnapshot freeze(Setup setup, Offer... offers) {
        if (setup == null || offers == null || Arrays.stream(offers).anyMatch(java.util.Objects::isNull)) {
            return new SyntheticSnapshot(null, null);
        }
        var source = new SyntheticIntentSlate(setup, offers);
        if (!source.graph.ready()) return new SyntheticSnapshot(source, List.of());
        var engine = new GraphMatchEngine(source.graph, 0.85, 50, 1e-6, 0.3, Map.of(), Map.of());
        var prepared = engine.prepare(source.profile);
        var published = MatchComparator.publishedAtOf(source.pool.stream().map(JobRequirement::job).toList());
        record Scored(JobRequirement requirement, MatchResult result) {}
        var scored = source.pool.stream().map(r -> new Scored(r, prepared.compute(0, source.profile.student().id(), r)))
                .sorted(Comparator.comparing(Scored::result, MatchComparator.byScore(published))).toList();
        var rows = new ArrayList<Ranked>();
        for (var pair : scored) {
            rows.add(new Ranked(source, rows.size() + 1, pair.result().jobId(), pair.requirement()));
        }
        return new SyntheticSnapshot(source, rows);
    }
}
