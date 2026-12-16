package com.dgut.skillmatch.server.identity;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Trusted, read-only server port. No production adapter exists.
 * M is an immutable member of the complete, unpaged, reviewed matching set.
 * Every readFresh must open a NEW consistent observation, not retimestamp a cache.
 * Read only authorization metadata until Ratings is called. Its data must belong
 * to that very observation; it must not requery an unfenced newer profile.
 */
public interface ScopeReader<M> {
    enum Flow { INTERACTIVE_SELF, SERVICE, DELEGATED }
    enum Role { STUDENT, ADVISOR, ADMIN }
    enum Purpose { SELF_SKILL_COMPARE, OTHER }

    record Subject(String issuer, String subject) {
        @Override public String toString() { return "Subject[redacted]"; }
    }

    record TokenRef(Subject subject, String clientId, String tokenId, Instant issued,
                    Instant notBefore, Instant expires) {
        @Override public String toString() { return "TokenRef[redacted]"; }
    }

    /**
     * Never reuse a generation after reassignment, transfer, disable/restore,
     * role change or revocation. Registration freezes these values at issuance.
     */
    record Binding(long userId, long tenantId, long membershipGeneration, long authorizationGeneration,
                   long profileId, long consentRevision, long policyRevision) {
        @Override public String toString() { return "Binding[redacted]"; }
    }

    record Registration(TokenRef token, String sessionRef, Binding issuedTo, Flow flow,
                        Purpose purpose, boolean active, Instant from, Instant until) {
        @Override public String toString() { return "Registration[redacted]"; }
    }

    record Mapping(Subject subject, Binding current, Role role, boolean enabled, boolean activeMembership) {}

    record Profile(long id, long ownerUserId, long tenantId, long revision, boolean readable) {
        @Override public String toString() { return "Profile[redacted]"; }
    }

    record Permission(Purpose purpose, boolean allowed, long revision, Instant from, Instant until) {
        boolean validAt(Instant time) {
            return purpose == Purpose.SELF_SKILL_COMPARE && allowed && revision > 0
                    && !time.isBefore(from) && time.isBefore(until);
        }
    }

    record SelfAuthorization(Binding owner, Permission consent, Permission evidencePolicy) {}

    // Includes both content and requirements approvals. "matching-only" is not display consent.
    record Approval(long jobId, String source, String grant, String content, String release, Instant released,
                    String matchRights, String review, Instant approved, String requirements) {
        @Override public String toString() { return "Approval[redacted]"; }
    }

    record Use(long tenantId, Approval approvedVersion, Permission aggregate, Permission derivedDisplay) {}

    /** Lists retain ambiguity: the adapter must not resolve duplicates by picking the first row. */
    record Authority(List<Registration> registrations, List<Mapping> mappings, List<Profile> profiles,
                     SelfAuthorization self, List<Use> uses) {
        public Authority {
            registrations = List.copyOf(registrations);
            mappings = List.copyOf(mappings);
            profiles = List.copyOf(profiles);
            uses = List.copyOf(uses);
        }

        @Override public String toString() { return "Authority[redacted]"; }
    }

    @FunctionalInterface
    interface Ratings {
        Map<Long, Integer> read(Profile owned) throws Exception;
    }

    record Snapshot<M>(long serial, Instant utc, boolean complete, Authority authority,
                       Map<Long, M> allMatches, Ratings ratings) {
        public Snapshot {
            allMatches = Map.copyOf(allMatches);
        }

        @Override public String toString() { return "Snapshot[redacted]"; }
    }

    /** Pre-existing server registration, independent of the subsequent joint reads. */
    List<Registration> registrations(TokenRef verifiedKey) throws Exception;

    Snapshot<M> readFresh(TokenRef verifiedKey) throws Exception;

    /** Pure extraction, not a lookup or approval of the current observed content. */
    Approval approvalOf(M member);
}
