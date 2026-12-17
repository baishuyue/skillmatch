package com.dgut.skillmatch.server.identity;

import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.ToLongFunction;
import java.util.regex.Pattern;

import static com.dgut.skillmatch.server.identity.ScopeReader.*;

/**
 * Offline composition boundary. The server supplies all ports once. Only a compact
 * credential and 2–3 job ids vary per request. Empty always means unavailable.
 */
public final class SelfScopeGuard<M, R> {
    private static final Pattern HASH = Pattern.compile("[0-9a-f]{64}");
    private static final Pattern GRANT = Pattern.compile("[0-9A-F]{32}");

    public record Bound(String sessionRef, long userId, long tenantId) {
        @Override public String toString() { return "Bound[redacted]"; }
    }

    /** Passed only to the trusted comparison core, never to the caller. */
    public record Frame<M>(long serial, Instant utc, long membershipRevision, Profile profile,
                           Permission consent, Permission evidencePolicy,
                           Map<Long, Integer> ratings, Map<Long, M> allMatches) {
        @Override public String toString() { return "Frame[redacted]"; }
    }

    @FunctionalInterface
    public interface Source<M> {
        Frame<M> readFresh() throws Exception;
    }

    @FunctionalInterface
    public interface Comparison<M, R> {
        List<R> compare(Bound bound, Source<M> source, List<Long> selected);
    }

    private final Clock clock;
    private final ResourceSubjectGate gate;
    private final ScopeReader<M> reader;
    private final Comparison<M, R> comparison;
    private final ToLongFunction<R> rowId;

    public SelfScopeGuard(RSAPublicKey trustedKey, Clock clock, ScopeReader<M> reader,
                          Comparison<M, R> comparison, ToLongFunction<R> rowId) {
        this(new ResourceSubjectGate(trustedKey, Objects.requireNonNull(clock)), clock, reader, comparison, rowId);
    }

    /** Synthetic proof only: an already pinned public key from trusted test startup. */
    SelfScopeGuard(RSAPublicKey trustedKey, Clock clock, int proofPort, ScopeReader<M> reader,
                   Comparison<M, R> comparison, ToLongFunction<R> rowId) {
        this(new ResourceSubjectGate(trustedKey, Objects.requireNonNull(clock), proofPort),
                clock, reader, comparison, rowId);
    }

    private SelfScopeGuard(ResourceSubjectGate gate, Clock clock, ScopeReader<M> reader,
                           Comparison<M, R> comparison, ToLongFunction<R> rowId) {
        this.clock = clock;
        this.gate = gate;
        this.reader = Objects.requireNonNull(reader);
        this.comparison = Objects.requireNonNull(comparison);
        this.rowId = Objects.requireNonNull(rowId);
    }

    public List<R> compare(String credential, List<Long> selected) {
        try {
            require(selected.size() <= 3);
            var ids = List.copyOf(selected);
            require(ids.size() >= 2 && ids.size() <= 3 && ids.stream().allMatch(id -> id > 0)
                    && new HashSet<>(ids).size() == ids.size());
            var verified = gate.authenticate(credential);
            var registration = unique(reader.registrations(verified.key()));
            var now = clock.instant();
            verifyRegistration(verified, registration, now);
            var owner = registration.issuedTo();
            var bound = new Bound(registration.sessionRef(), owner.userId(), owner.tenantId());
            var window = new Window(verified, registration, ids, now);
            try {
                var rows = List.copyOf(comparison.compare(bound, window, ids));
                require(rows.size() == ids.size());
                for (int i = 0; i < ids.size(); i++) require(rowId.applyAsLong(rows.get(i)) == ids.get(i));
                window.beforeRelease();
                return rows;
            } finally {
                window.closed = true;
            }
        } catch (InterruptedException cancelled) {
            Thread.currentThread().interrupt();
            return List.of();
        } catch (Exception unavailable) {
            // Never return a partial result, a previous preview, or a reason containing private data.
            return List.of();
        }
    }

    private static void verifyRegistration(ResourceSubjectGate.Verified verified, Registration record, Instant now) {
        verified.checkTime(now);
        var b = record.issuedTo();
        require(record.token().equals(verified.key()) && record.active() && !record.sessionRef().isBlank()
                && record.flow() == Flow.INTERACTIVE_SELF && record.purpose() == Purpose.SELF_SKILL_COMPARE
                && !verified.key().issued().isBefore(record.from()) && now.isBefore(record.until())
                && b.userId() > 0 && b.tenantId() > 0 && b.profileId() > 0
                && b.membershipGeneration() > 0 && b.authorizationGeneration() > 0);
    }

    private final class Window implements Source<M> {
        private final ResourceSubjectGate.Verified verified;
        private final Registration registration;
        private final List<Long> ids;
        private Instant checked;
        private Instant deadline;
        private Snapshot<M> last;
        private Map<Long, Integer> levels;
        private int attempts;
        private int completed;
        private boolean closed;

        Window(ResourceSubjectGate.Verified verified, Registration registration, List<Long> ids, Instant now) {
            this.verified = verified;
            this.registration = registration;
            this.ids = ids;
            this.checked = now;
        }

        @Override
        public Frame<M> readFresh() throws Exception {
            require(!closed && ++attempts <= 2);
            Instant start = tick();
            var fresh = reader.readFresh(verified.key());
            Instant end = tick();
            require(fresh.complete() && fresh.serial() > 0
                    && !fresh.utc().isBefore(start) && !fresh.utc().isAfter(end));
            if (last != null) {
                require(last.serial() < fresh.serial() && last.utc().isBefore(fresh.utc())
                        && last.authority().equals(fresh.authority()) && last.allMatches().equals(fresh.allMatches()));
            }
            // Intervals are half-open and the clock cannot move backwards. Pin
            // their earliest end once per frame instead of rescanning every job.
            deadline = authorize(fresh);
            require(tick().isBefore(deadline));
            var authority = fresh.authority();
            var profile = unique(authority.profiles());
            var current = Map.copyOf(fresh.ratings().read(profile));
            require(current.entrySet().stream().allMatch(e ->
                    e.getKey() > 0 && e.getValue() >= 1 && e.getValue() <= 5));
            require(levels == null || levels.equals(current));
            require(tick().isBefore(deadline));
            last = fresh;
            levels = current;
            completed++;
            return new Frame<>(last.serial(), last.utc(), registration.issuedTo().membershipGeneration(),
                    profile, authority.self().consent(), authority.self().evidencePolicy(), levels, last.allMatches());
        }

        private Instant tick() {
            var now = clock.instant();
            require(!now.isBefore(checked));
            verifyRegistration(verified, registration, now);
            checked = now;
            return now;
        }

        private void beforeRelease() {
            require(attempts == 2 && completed == 2);
            require(tick().isBefore(deadline));
        }

        private Instant authorize(Snapshot<M> frame) {
            var now = frame.utc();
            var authority = frame.authority();
            var owner = registration.issuedTo();
            require(registration.equals(unique(authority.registrations())));
            var mapping = unique(authority.mappings());
            require(mapping.subject().equals(verified.key().subject()) && mapping.current().equals(owner)
                    && mapping.role() == Role.STUDENT && mapping.enabled() && mapping.activeMembership());
            var profile = unique(authority.profiles());
            require(profile.id() == owner.profileId() && profile.ownerUserId() == owner.userId()
                    && profile.tenantId() == owner.tenantId() && profile.revision() > 0 && profile.readable());
            var self = authority.self();
            require(owner.equals(self.owner())
                    && self.consent().revision() == owner.consentRevision() && self.consent().validAt(now)
                    && self.evidencePolicy().revision() == owner.policyRevision() && self.evidencePolicy().validAt(now));

            // Never shrink the denominator to make permissions pass. Every member
            // needs aggregate use; selected rows need a separate disclosure grant.
            var all = frame.allMatches();
            require(all.keySet().containsAll(ids) && authority.uses().size() == all.size());
            var expires = earlier(self.consent().until(), self.evidencePolicy().until());
            var seen = new HashSet<Long>();
            for (Use use : authority.uses()) {
                var approval = use.approvedVersion();
                long id = approval.jobId();
                require(use.tenantId() == owner.tenantId() && id > 0 && seen.add(id) && all.containsKey(id)
                        && approval.equals(reader.approvalOf(all.get(id))) && approved(approval, now)
                        && use.aggregate().validAt(now));
                expires = earlier(expires, use.aggregate().until());
                if (ids.contains(id)) {
                    require(use.derivedDisplay().validAt(now));
                    expires = earlier(expires, use.derivedDisplay().until());
                }
            }
            return expires;
        }
    }

    private static Instant earlier(Instant a, Instant b) {
        return a.isBefore(b) ? a : b;
    }

    private static boolean approved(Approval proof, Instant now) {
        return !proof.source().isBlank() && !proof.release().isBlank()
                && !proof.matchRights().isBlank() && !proof.review().isBlank()
                && GRANT.matcher(proof.grant()).matches() && HASH.matcher(proof.content()).matches()
                && HASH.matcher(proof.requirements()).matches() && !proof.approved().isBefore(proof.released())
                && !now.isBefore(proof.approved());
    }

    private static <T> T unique(List<T> values) {
        require(values.size() == 1);
        return values.getFirst();
    }

    private static void require(boolean allowed) {
        if (!allowed) throw new IllegalStateException("unavailable");
    }
}
