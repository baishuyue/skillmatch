package com.dgut.skillmatch.recommendation;

import com.dgut.skillmatch.recommendation.SelectedMatchPreview.Member;
import com.dgut.skillmatch.recommendation.SelectedMatchPreview.Row;
import com.dgut.skillmatch.recommendation.SyntheticPreviewSource.Pool;
import com.dgut.skillmatch.server.identity.OfflineIssuer;
import com.dgut.skillmatch.server.identity.ScopeReader;
import com.dgut.skillmatch.server.identity.SelfScopeGuard;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.dgut.skillmatch.recommendation.SyntheticPreviewSource.Pool.*;
import static com.dgut.skillmatch.server.identity.OfflineIssuer.*;
import static com.dgut.skillmatch.server.identity.ScopeReader.*;
import static com.dgut.skillmatch.server.identity.ScopeReader.Purpose.SELF_SKILL_COMPARE;
import static org.junit.jupiter.api.Assertions.*;

/** No real accounts, SQL, listeners or sessions. Only the original core computes scores. */
class SyntheticAuthenticatedPreviewTest {
    private static final Instant NEXT = START.plusSeconds(1);
    private static final Instant END = START.plusSeconds(300);
    private static final Subject SUBJECT = new Subject("https://issuer.skillmatch.invalid/", "student-A");
    private static final TokenRef REF = new TokenRef(SUBJECT, "skillmatch-desktop-preview", "test-reference-A",
            START, START, START.plusSeconds(120));
    private static final Binding OWNER = new Binding(7, 2, 1, 3, 71, 5, 5);
    private static final Registration SESSION = new Registration(REF, "session-A", OWNER,
            Flow.INTERACTIVE_SELF, SELF_SKILL_COMPARE, true, START, END);
    private static final Mapping STUDENT = new Mapping(SUBJECT, OWNER, Role.STUDENT, true, true);
    private static final Profile MINE = new Profile(71, 7, 2, 1, true);
    private static final Permission OPEN = new Permission(SELF_SKILL_COMPARE, true, 5, START, END);
    private static final Permission DENIED = new Permission(SELF_SKILL_COMPARE, false, 5, START, END);
    private static final Permission SHORT = new Permission(SELF_SKILL_COMPARE, true, 5, START, NEXT);
    private static final List<Long> BA = List.of(102L, 101L);

    // Freeze the separate use ledger *before* any observation, from the original
    // fixture's pinned approvals. Never create a grant from the observed receipt.
    private static final Map<Long, Member> APPROVED =
            SyntheticPreviewSource.read(1, START, null, ABDE).facts().allMatches();

    private static Approval receipt(Member member) {
        var p = member.receipt();
        return new Approval(p.jobId(), p.source(), p.grant(), p.content(), p.release(), p.released(),
                p.matchRights(), p.review(), p.approved(), p.requirements());
    }

    private static Use permit(long id, Permission aggregate, Permission display) {
        return new Use(2, receipt(APPROVED.get(id)), aggregate, display);
    }

    private static SelectedMatchPreview.Access access(Permission p) {
        return new SelectedMatchPreview.Access(p.allowed(), p.revision(), p.from(), p.until());
    }

    // The sole bridge to the package-private M1b types. Bound comes from the
    // independent registration, never the snapshot or user-selected job ids.
    private static List<Row> preview(SelfScopeGuard.Bound bound, SelfScopeGuard.Source<Member> source,
                                     List<Long> selected) {
        var request = new SelectedMatchPreview.Request(bound.sessionRef(), bound.userId(), bound.tenantId(),
                SelectedMatchPreview.Purpose.SELF_SKILL_COMPARE);
        var input = new SelectedMatchPreview.RequestBoundSource(request, () -> {
            var observation = source.readFresh();
            var p = observation.profile();
            var profile = new SelectedMatchPreview.Profile(p.id(), p.ownerUserId(), p.tenantId(), 1,
                    p.readable(), p.revision(), observation.ratings());
            var self = new SelectedMatchPreview.Scope(request, com.dgut.skillmatch.model.Role.STUDENT,
                    true, observation.membershipRevision(), profile, access(observation.consent()),
                    access(observation.evidencePolicy()));
            var facts = new SelectedMatchPreview.Facts(self, observation.allMatches());
            return new SelectedMatchPreview.Frame(observation.serial(), observation.utc(), true, facts);
        });
        return new SelectedMatchPreview(input).compare(selected);
    }

    /** Mutable test setup only. Each read below freezes a separate immutable snapshot. */
    private static final class Setup {
        Pool pool = ABD;
        List<Registration> sessions = List.of(SESSION);
        List<Mapping> mappings = List.of(STUDENT);
        List<Profile> profiles = List.of(MINE);
        SelfAuthorization self = new SelfAuthorization(OWNER, OPEN, OPEN);
        Map<Long, Integer> levels = Map.of(11L, 2, 12L, 1);
        Use a = permit(101, OPEN, OPEN);
        Use d = permit(104, OPEN, DENIED); // aggregation only
        boolean complete = true;

        void mapping(Binding current, Role role, boolean enabled, boolean member) {
            mappings = List.of(new Mapping(SUBJECT, current, role, enabled, member));
        }

        Authority authority(Map<Long, Member> matches) {
            var rights = new ArrayList<Use>();
            if (a != null) rights.add(a);
            rights.add(permit(102, OPEN, OPEN));
            if (matches.containsKey(104L) && d != null) rights.add(d);
            if (matches.containsKey(105L)) rights.add(permit(105, OPEN, OPEN));
            return new Authority(sessions, mappings, profiles, self, rights);
        }
    }

    private static final class Server extends Clock implements ScopeReader<Member> {
        final Setup first = new Setup();
        final Setup second = new Setup();
        List<Registration> registered = List.of(SESSION);
        int lookups, frames, ratingReads;
        Instant now = START;
        Instant secondTime = NEXT;
        long secondSerial = 2;
        boolean interrupt;
        boolean expireAfterComparison;
        boolean expireDuringRatings;

        @Override public Instant instant() { return now; }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { throw new UnsupportedOperationException(); }

        @Override
        public List<Registration> registrations(TokenRef token) {
            lookups++;
            assertEquals(REF, token);
            return registered;
        }

        @Override
        public Snapshot<Member> readFresh(TokenRef token) throws InterruptedException {
            assertEquals(REF, token);
            boolean initial = ++frames == 1;
            if (!initial && interrupt) throw new InterruptedException();
            var setup = initial ? first : second;
            long serial = initial ? 1 : secondSerial;
            if (!initial) now = secondTime;
            var frame = SyntheticPreviewSource.read(serial, now, null, setup.pool);
            var matches = frame.facts().allMatches();
            var levels = setup.levels;
            return new Snapshot<>(serial, frame.utc(), setup.complete, setup.authority(matches), matches, owned -> {
                ratingReads++;
                assertEquals(71, owned.id());
                if (expireDuringRatings) now = REF.expires();
                return levels;
            });
        }

        @Override public Approval approvalOf(Member member) { return receipt(member); }

        SelfScopeGuard<Member, Row> guard() {
            return new SelfScopeGuard<>(PUBLIC, this, this, (bound, source, ids) -> {
                assertEquals(new SelfScopeGuard.Bound("session-A", 7, 2), bound);
                var result = preview(bound, source, ids);
                if (expireAfterComparison) now = REF.expires();
                return result;
            }, Row::jobId);
        }

        List<Row> compare() {
            return guard().compare(issue(), BA);
        }
    }

    @ParameterizedTest
    @EnumSource(Pool.class)
    void trueFullScopeDrivesScoresButOnlySelectedOrderedRowsLeaveTheGuard(Pool pool) {
        var server = new Server();
        server.first.pool = server.second.pool = pool;
        var result = server.compare();
        double expected = switch (pool) {
            case AB, D_CHANGED -> 67.1;
            case ABD -> 65.0;
            case ABDE -> 65.4;
        };
        assertEquals(BA, result.stream().map(Row::jobId).toList());
        for (var row : result) {
            assertEquals(Optional.of(new SelectedMatchPreview.Interval(expected, expected)), row.interval());
            assertEquals(1, row.met());
            assertEquals(1, row.below());
        }
        assertEquals(1, server.lookups);
        assertEquals(2, server.frames);
        assertEquals(2, server.ratingReads);
        assertThrows(UnsupportedOperationException.class, result::clear);
    }

    @Test
    void onlyDocumentedDisplayColumnsAreReturnedAndEmptyRequirementsHaveNoInterval() {
        var server = new Server();
        server.first.pool = server.second.pool = ABDE;
        var rows = server.guard().compare(OfflineIssuer.issueWithUnrelatedProfileClaims(), List.of(105L, 102L, 101L));
        assertEquals(3, rows.size());
        assertEquals(new Row(105, "合成岗位E", "合成单位", 0, 0, 0, 0, Optional.empty()), rows.getFirst());
        assertEquals(List.of("jobId", "title", "companyName", "required", "met", "below", "unknown", "interval"),
                Arrays.stream(Row.class.getRecordComponents()).map(c -> c.getName()).toList());
    }

    @Test
    void missingRatingsRemainUnknown() {
        var server = new Server();
        server.first.levels = server.second.levels = Map.of();
        var rows = server.compare();
        assertEquals(2, rows.size());
        assertTrue(rows.stream().allMatch(row -> row.interval().isEmpty() && row.unknown() == 2 && row.below() == 0));
    }

    @Test
    void selectionBoundsAreCheckedBeforeAnyBusinessRead() {
        var server = new Server();
        var guard = server.guard();
        for (var invalid : List.of(List.<Long>of(), List.of(101L), List.of(101L, 101L), List.of(0L, 101L),
                List.of(101L, 102L, 104L, 105L), Arrays.asList(null, 101L))) {
            assertTrue(guard.compare(issue(), invalid).isEmpty());
        }
        assertEquals(0, server.lookups);
        assertEquals(0, server.frames);
    }

    @Test
    void selectingAnAggregationOnlyOrMissingJobDeniesBeforeRatings() {
        for (long other : List.of(104L, 999L)) {
            var server = new Server();
            assertTrue(server.guard().compare(issue(), List.of(101L, other)).isEmpty());
            assertEquals(0, server.ratingReads);
        }
    }

    @Test
    void registrationMustBeUniqueActiveInteractiveAndBoundToTheVerifiedIdentityAndIssuance() {
        var wrongId = new TokenRef(SUBJECT, REF.clientId(), "different", START, START, REF.expires());
        var wrongClient = new TokenRef(SUBJECT, "different", REF.tokenId(), START, START, REF.expires());
        var wrongTime = new TokenRef(SUBJECT, REF.clientId(), REF.tokenId(), START, START, END);
        for (var records : List.of(List.<Registration>of(), List.of(SESSION, SESSION),
                List.of(session(wrongId, Flow.INTERACTIVE_SELF, true, END)),
                List.of(session(wrongClient, Flow.INTERACTIVE_SELF, true, END)),
                List.of(session(wrongTime, Flow.INTERACTIVE_SELF, true, END)),
                List.of(session(REF, Flow.SERVICE, true, END)),
                List.of(session(REF, Flow.DELEGATED, true, END)),
                List.of(session(REF, Flow.INTERACTIVE_SELF, false, END)),
                List.of(session(REF, Flow.INTERACTIVE_SELF, true, START)))) {
            var server = new Server();
            server.registered = records;
            assertTrue(server.compare().isEmpty());
            assertEquals(1, server.lookups);
            assertEquals(0, server.frames);
        }
    }

    private static Registration session(TokenRef token, Flow flow, boolean active, Instant until) {
        return new Registration(token, "session-A", OWNER, flow, SELF_SKILL_COMPARE, active, START, until);
    }

    enum Denial {
        REVOKED_SESSION, MISSING_SESSION, NO_MAPPING, TWO_MAPPINGS, WRONG_ISSUER, OTHER_SUBJECT,
        OTHER_USER, OTHER_TENANT, INACTIVE, NOT_MEMBER, ADVISOR, ADMIN, TRANSFER_BACK, RESTORED_ACCOUNTS,
        TWO_PROFILES, WRONG_OWNER, WRONG_ORG, UNREADABLE, OTHER_CONSENT, NO_CONSENT, WRONG_PURPOSE,
        OLD_CONSENT, OLD_POLICY, NO_POLICY, NO_AGGREGATE, NO_DISPLAY, NO_UNSELECTED_GRANT,
        UNSELECTED_DENIED, DUPLICATE, WRONG_GRANT_ORG, WRONG_REQUIREMENTS, WRONG_CONTENT, INCOMPLETE
    }

    private static void deny(Setup s, Denial reason) {
        var other = new Binding(8, 2, 1, 3, 81, 5, 5);
        switch (reason) {
            case REVOKED_SESSION -> s.sessions = List.of(session(REF, Flow.INTERACTIVE_SELF, false, END));
            case MISSING_SESSION -> s.sessions = List.of();
            case NO_MAPPING -> s.mappings = List.of();
            case TWO_MAPPINGS -> s.mappings = List.of(STUDENT, STUDENT);
            case WRONG_ISSUER -> s.mappings = List.of(new Mapping(new Subject("other", SUBJECT.subject()),
                    OWNER, Role.STUDENT, true, true));
            case OTHER_SUBJECT -> s.mappings = List.of(new Mapping(new Subject(SUBJECT.issuer(), "other"),
                    OWNER, Role.STUDENT, true, true));
            case OTHER_USER -> s.mapping(other, Role.STUDENT, true, true);
            case OTHER_TENANT -> s.mapping(new Binding(7, 3, 1, 3, 71, 5, 5), Role.STUDENT, true, true);
            case INACTIVE -> s.mapping(OWNER, Role.STUDENT, false, true);
            case NOT_MEMBER -> s.mapping(OWNER, Role.STUDENT, true, false);
            case ADVISOR -> s.mapping(OWNER, Role.ADVISOR, true, true);
            case ADMIN -> s.mapping(OWNER, Role.ADMIN, true, true);
            case TRANSFER_BACK -> s.mapping(new Binding(7, 2, 2, 3, 71, 5, 5), Role.STUDENT, true, true);
            case RESTORED_ACCOUNTS -> s.mapping(new Binding(7, 2, 1, 4, 71, 5, 5), Role.STUDENT, true, true);
            case TWO_PROFILES -> s.profiles = List.of(MINE, MINE);
            case WRONG_OWNER -> s.profiles = List.of(new Profile(71, 8, 2, 1, true));
            case WRONG_ORG -> s.profiles = List.of(new Profile(71, 7, 3, 1, true));
            case UNREADABLE -> s.profiles = List.of(new Profile(71, 7, 2, 1, false));
            case OTHER_CONSENT -> s.self = new SelfAuthorization(other, OPEN, OPEN);
            case NO_CONSENT -> s.self = new SelfAuthorization(OWNER, DENIED, OPEN);
            case WRONG_PURPOSE -> s.self = new SelfAuthorization(OWNER,
                    new Permission(Purpose.OTHER, true, 5, START, END), OPEN);
            case OLD_CONSENT -> s.self = new SelfAuthorization(OWNER, revised(), OPEN);
            case OLD_POLICY -> s.self = new SelfAuthorization(OWNER, OPEN, revised());
            case NO_POLICY -> s.self = new SelfAuthorization(OWNER, OPEN, DENIED);
            case NO_AGGREGATE -> s.a = permit(101, DENIED, OPEN);
            case NO_DISPLAY -> s.a = permit(101, OPEN, DENIED);
            case NO_UNSELECTED_GRANT -> s.d = null;
            case UNSELECTED_DENIED -> s.d = permit(104, DENIED, DENIED);
            case DUPLICATE -> s.d = permit(101, OPEN, DENIED);
            case WRONG_GRANT_ORG -> s.d = new Use(3, s.d.approvedVersion(), OPEN, DENIED);
            case WRONG_REQUIREMENTS, WRONG_CONTENT -> {
                var p = s.d.approvedVersion();
                var changed = new Approval(p.jobId(), p.source(), p.grant(),
                        reason == Denial.WRONG_CONTENT ? "0".repeat(64) : p.content(),
                        p.release(), p.released(), p.matchRights(), p.review(), p.approved(),
                        reason == Denial.WRONG_REQUIREMENTS ? "0".repeat(64) : p.requirements());
                s.d = new Use(2, changed, OPEN, DENIED);
            }
            case INCOMPLETE -> s.complete = false;
        }
    }

    private static Permission revised() {
        return new Permission(SELF_SKILL_COMPARE, true, 6, START, END);
    }

    @ParameterizedTest
    @EnumSource(Denial.class)
    void denialOnEitherObservationPrecedesAnyRatingsInThatObservation(Denial reason) {
        var first = new Server();
        deny(first.first, reason);
        assertTrue(first.compare().isEmpty());
        assertEquals(1, first.frames);
        assertEquals(0, first.ratingReads);
        var last = new Server();
        deny(last.second, reason);
        assertTrue(last.compare().isEmpty());
        assertEquals(2, last.frames);
        assertEquals(1, last.ratingReads);
    }

    enum Race { CONTENT, PROFILE, DISPLAY, AGGREGATE, LEVELS, TIME, SERIAL, CONSENT_END,
        POLICY_END, AGGREGATE_END, DISPLAY_END, TOKEN_END, DURING_RATINGS, AT_RELEASE }

    @ParameterizedTest
    @EnumSource(Race.class)
    void aSecondFreshReadAndValidThroughReleaseAreRequired(Race race) {
        var s = new Server();
        switch (race) {
            case CONTENT -> s.second.pool = D_CHANGED;
            case PROFILE -> s.second.profiles = List.of(new Profile(71, 7, 2, 2, true));
            case DISPLAY -> s.second.a = permit(101, OPEN, revised());
            case AGGREGATE -> s.second.d = permit(104, revised(), DENIED);
            case LEVELS -> s.second.levels = Map.of(11L, 2, 12L, 1, 99L, 3);
            case TIME -> s.secondTime = START;
            case SERIAL -> s.secondSerial = 1;
            case CONSENT_END -> s.first.self = s.second.self = new SelfAuthorization(OWNER, SHORT, OPEN);
            case POLICY_END -> s.first.self = s.second.self = new SelfAuthorization(OWNER, OPEN, SHORT);
            case AGGREGATE_END -> s.first.d = s.second.d = permit(104, SHORT, DENIED);
            case DISPLAY_END -> s.first.a = s.second.a = permit(101, OPEN, SHORT);
            case TOKEN_END -> s.secondTime = REF.expires();
            case DURING_RATINGS -> s.expireDuringRatings = true;
            case AT_RELEASE -> s.expireAfterComparison = true;
        }
        assertTrue(s.compare().isEmpty());
        assertEquals(race == Race.DURING_RATINGS ? 1 : 2, s.frames);
        assertEquals(race == Race.AT_RELEASE || race == Race.LEVELS ? 2 : 1, s.ratingReads);
    }

    @Test
    void anAlreadyUsedCredentialCannotFollowARestoredMembership() {
        var server = new Server();
        var guard = server.guard();
        var credential = issue();
        assertEquals(2, guard.compare(credential, BA).size());
        deny(server.second, Denial.TRANSFER_BACK);
        assertTrue(guard.compare(credential, BA).isEmpty());
        assertEquals(2, server.lookups);
        assertEquals(3, server.frames);
        assertEquals(2, server.ratingReads);
    }

    @Test
    void noResultIfTheCoreSkipsItsFreshReadOrReturnsTheWrongRows() {
        var server = new Server();
        var saved = server.compare();
        assertEquals(2, saved.size());
        var skipped = new SelfScopeGuard<Member, Row>(PUBLIC, server, server,
                (bound, source, ids) -> saved, Row::jobId);
        assertTrue(skipped.compare(issue(), BA).isEmpty());
        var next = new Server();
        var reversed = new SelfScopeGuard<Member, Row>(PUBLIC, next, next,
                (bound, source, ids) -> preview(bound, source, ids).reversed(), Row::jobId);
        assertTrue(reversed.compare(issue(), BA).isEmpty());
        assertEquals(2, next.ratingReads);
    }

    @Test
    void noReuseAfterEarlierSuccessAndCancellationIsPreserved() {
        var s = new Server();
        var guard = s.guard();
        assertEquals(2, guard.compare(issue(), BA).size());
        s.interrupt = true;
        try {
            assertTrue(guard.compare(issue(), BA).isEmpty());
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
    }
}
