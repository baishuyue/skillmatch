package check;

import com.dgut.skillmatch.model.JobSkill;
import com.dgut.skillmatch.model.RequirementType;
import com.dgut.skillmatch.recommendation.EvidenceRanker;
import com.dgut.skillmatch.recommendation.EvidenceRanker.Opening;
import com.dgut.skillmatch.recommendation.EvidenceRanker.State;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.LongStream;

/** A separate named module. Only the packaged public API and java.base are available. */
public final class RankCheck {
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static void verifyModule(Path jar) throws Exception {
        var type = EvidenceRanker.class;
        var module = type.getModule();
        check(module.isNamed() && module.getName().equals("com.dgut.skillmatch.comparison"), "wrong module");
        var origin = type.getProtectionDomain().getCodeSource().getLocation();
        check(Path.of(origin.toURI()).toRealPath().equals(jar.toRealPath()), "not the requested JAR");
        var descriptor = module.getDescriptor();
        check(!descriptor.isAutomatic() && !descriptor.isOpen() && descriptor.opens().isEmpty(), "open module");
        check(descriptor.requires().size() == 1 && descriptor.requires().iterator().next().name().equals("java.base"),
                "unexpected runtime dependency");
        check(descriptor.mainClass().isEmpty() && descriptor.uses().isEmpty() && descriptor.provides().isEmpty(),
                "application or service entry point");
        var packages = Set.of("com.dgut.skillmatch.model", "com.dgut.skillmatch.recommendation");
        check(descriptor.packages().equals(packages) && descriptor.exports().size() == packages.size()
                && descriptor.exports().stream().noneMatch(e -> e.isQualified()), "wrong exports");
    }

    private static Opening job(long id, long... skills) {
        return new Opening(id, "Job " + id, "Company", LongStream.of(skills)
                .mapToObj(s -> new JobSkill(id, s, "Skill " + s, RequirementType.REQUIRED, 2, BigDecimal.ONE))
                .toList());
    }

    private static void verifyPool(List<Opening> jobs, double expected, List<Long> ids) {
        var rows = EvidenceRanker.rank(Map.of(11L, 2, 12L, 1), jobs);
        check(rows.stream().map(row -> row.opening().jobId()).toList().equals(ids), "rank order");
        for (var row : rows) {
            long id = row.opening().jobId();
            if (id == 105) {
                check(row.required() == 0 && row.range().isEmpty(), "no requirements must mean no score");
            } else {
                var range = row.range().orElseThrow();
                double score = id == 104 ? 100.0 : expected;
                check(range.lower() == score && range.upper() == score, "wrong score for " + id);
            }
        }
    }

    public static void main(String[] args) throws Exception {
        verifyModule(Path.of(args[0]));
        var a = job(101, 11, 12);
        var b = job(102, 11, 12);
        var d = job(104, 11);
        var e = job(105);
        verifyPool(List.of(b, a), 67.1, List.of(101L, 102L));
        verifyPool(List.of(a, b, d), 65.0, List.of(104L, 101L, 102L));
        verifyPool(List.of(a, b, d, e), 65.4, List.of(104L, 101L, 102L, 105L));

        var half = EvidenceRanker.rank(Map.of(11L, 2), List.of(a)).getFirst();
        check(half.met() == 1 && half.unknown() == 1 && half.checks().getLast().state() == State.UNKNOWN,
                "missing rating treated as a shortfall");
        var range = half.range().orElseThrow();
        check(range.lower() < range.upper(), "exactly half unknown still has a range");
        var none = EvidenceRanker.rank(Map.of(), List.of(a)).getFirst();
        check(none.unknown() == 2 && none.range().isEmpty(), "too many unknowns for a score");
        System.out.println("Named JAR: A/B 67.1 -> 65.0 -> 65.4; D 100; E unscored; missing stays unknown.");
    }
}
