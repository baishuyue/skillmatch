package com.dgut.skillmatch.recommendation;

import com.dgut.skillmatch.model.JobSkill;
import com.dgut.skillmatch.model.RequirementType;
import com.dgut.skillmatch.recommendation.SelectedMatchPreview.Member;
import com.dgut.skillmatch.recommendation.SelectedMatchPreview.Receipt;
import com.dgut.skillmatch.recommendation.SelectedMatchPreview.Row;
import com.dgut.skillmatch.server.identity.ScopeReader;
import com.dgut.skillmatch.server.identity.SelfScopeGuard;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.ToLongFunction;
import java.util.stream.LongStream;

import static com.dgut.skillmatch.server.identity.ScopeReader.*;

/** An independent synthetic enrollment reader and packaged comparison fixture. */
public final class ProofComparison {
    private ProofComparison() {}

    public interface Adapter {
        <M, R> SelfScopeGuard<M, R> guard(Clock clock, ScopeReader<M> directory,
                                         SelfScopeGuard.Comparison<M, R> compare, ToLongFunction<R> id);
    }

    public record Result(List<Long> jobs, List<Double> lower, List<Double> upper, List<String> fields,
                         int lookups, int observations, int ratingReads) {}

    public static Result exercise(String credential, Adapter adapter,
                                  Function<TokenRef, List<Registration>> register, Subject learner, Binding owner, boolean revoke) {
        var data = new Fixture(register, learner, owner, revoke);
        var rows = adapter.guard(data, data, SyntheticComparisonBridge::preview, Row::jobId)
                .compare(credential, List.of(102L, 101L));
        return new Result(rows.stream().map(Row::jobId).toList(),
                rows.stream().map(row -> row.interval().orElseThrow().lower()).toList(),
                rows.stream().map(row -> row.interval().orElseThrow().upper()).toList(),
                Arrays.stream(Row.class.getRecordComponents()).map(c -> c.getName()).toList(),
                data.lookups, data.reads, data.ratingReads);
    }

    public static void requireProductJars() throws Exception {
        requireOrigin(SelfScopeGuard.class, Path.of(System.getProperty("proof.identity")));
        var core = Path.of(System.getProperty("proof.comparison"));
        requireOrigin(EvidenceRanker.class, core);
        requireOrigin(SelectedMatchPreview.class, core);
    }

    private static void requireOrigin(Class<?> type, Path jar) throws Exception {
        if (!java.nio.file.Files.isRegularFile(jar) || !jar.getFileName().toString().endsWith(".jar")
                || !jar.toRealPath().equals(Path.of(type.getProtectionDomain().getCodeSource().getLocation()
                .toURI()).toRealPath())) throw new IllegalStateException("proof requires two product JARs");
    }

    private static final Instant TRUSTED_SINCE = Instant.parse("2026-01-01T00:00:00Z");
    private static final Approval A = approval(101, "1");
    private static final Approval B = approval(102, "2");
    private static final Approval D = approval(104, "4");
    private static final Map<Long, Member> REVIEWED = Map.of(
            101L, member(A, 11, 12), 102L, member(B, 11, 12), 104L, member(D, 11));

    private static Approval approval(long id, String marker) {
        return new Approval(id, "synthetic-review", marker.repeat(32), marker.repeat(64), "publication",
                TRUSTED_SINCE, "aggregate-approved", "reviewed", TRUSTED_SINCE, marker.repeat(64));
    }

    private static Member member(Approval p, long... skills) {
        var opening = new EvidenceRanker.Opening(p.jobId(), "Fixture " + p.jobId(), "Fixture employer",
                LongStream.of(skills).mapToObj(skill -> new JobSkill(p.jobId(), skill, "Skill " + skill,
                        RequirementType.REQUIRED, 2, BigDecimal.ONE)).toList());
        return new Member(opening, List.of(), new Receipt(p.jobId(), p.source(), p.grant(), p.content(),
                p.release(), p.released(), p.matchRights(), p.review(), p.approved(), p.requirements()));
    }

    private static final class Fixture extends Clock implements ScopeReader<Member> {
        final Function<TokenRef, List<Registration>> directory;
        final boolean revoke;
        final Subject learner;
        final Binding owner;
        final Clock wall = Clock.systemUTC();
        boolean consentWithdrawn;
        int lookups, reads, ratingReads;

        Fixture(Function<TokenRef, List<Registration>> directory, Subject learner, Binding owner, boolean revoke) {
            this.directory = directory;
            this.learner = learner;
            this.owner = owner;
            this.revoke = revoke;
        }

        @Override public Instant instant() { return wall.instant(); }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { throw new UnsupportedOperationException(); }

        @Override public List<Registration> registrations(TokenRef key) {
            lookups++;
            return directory.apply(key);
        }

        @Override public Snapshot<Member> readFresh(TokenRef key) {
            reads++;
            var observed = wall.instant();
            var regist = directory.apply(key);
            var auth = new Permission(Purpose.SELF_SKILL_COMPARE, true, 5, TRUSTED_SINCE, key.expires());
            var noDisplay = new Permission(Purpose.SELF_SKILL_COMPARE, false, 5, TRUSTED_SINCE, key.expires());
            var audience = new Mapping(learner, owner, Role.STUDENT, true, true);
            var consent = consentWithdrawn
                    ? new Permission(Purpose.SELF_SKILL_COMPARE, false, 6, TRUSTED_SINCE, key.expires()) : auth;
            var profile = new Profile(71, 7, 2, 1, true);
            var authority = new Authority(regist, List.of(audience), List.of(profile),
                    new SelfAuthorization(owner, consent, auth), List.of(
                    new Use(2, A, auth, auth), new Use(2, B, auth, auth), new Use(2, D, auth, noDisplay)));
            return new Snapshot<>(reads, observed, true, authority, REVIEWED, read -> {
                if (!read.equals(profile)) throw new AssertionError("wrong profile read");
                ratingReads++;
                if (revoke) consentWithdrawn = true;
                return Map.of(11L, 2, 12L, 1);
            });
        }

        @Override public Approval approvalOf(Member member) {
            var p = member.receipt();
            return new Approval(p.jobId(), p.source(), p.grant(), p.content(), p.release(), p.released(),
                    p.matchRights(), p.review(), p.approved(), p.requirements());
        }
    }
}
