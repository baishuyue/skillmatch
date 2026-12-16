package com.dgut.skillmatch.recommendation;

import com.dgut.skillmatch.model.JobMajor;
import com.dgut.skillmatch.model.Role;
import com.dgut.skillmatch.recommendation.EvidenceRanker.Assessment;
import com.dgut.skillmatch.recommendation.EvidenceRanker.Opening;

import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Isolated self-comparison, not a desktop or server entry point. Only the synthetic
 * test adapter exists. A future trusted composition root must bind the request
 * independently of the returned frames; the session reference is not a credential.
 */
final class SelectedMatchPreview {
    private static final Pattern GRANT = Pattern.compile("[0-9A-F]{32}");
    private static final Pattern HASH = Pattern.compile("[0-9a-f]{64}");

    enum Purpose { SELF_SKILL_COMPARE }

    record Request(String sessionRef, long actorUserId, long tenantId, Purpose purpose) {
        private boolean valid() {
            return text(sessionRef) && actorUserId > 0 && tenantId > 0 && purpose == Purpose.SELF_SKILL_COMPARE;
        }
    }

    record Access(boolean allowed, long revision, Instant from, Instant until) {
        private boolean effective(Instant utc) {
            return allowed && revision > 0 && !utc.isBefore(from) && utc.isBefore(until);
        }
    }

    record Profile(long profileId, long ownerUserId, long tenantId, int count, boolean readable,
                   long revision, Map<Long, Integer> selfRatings) {
        Profile {
            selfRatings = Map.copyOf(selfRatings);
        }

        private boolean belongsTo(Request request) {
            if (count != 1 || !readable || profileId <= 0 || revision <= 0
                    || ownerUserId != request.actorUserId || tenantId != request.tenantId) return false;
            return selfRatings.entrySet().stream().allMatch(e ->
                    e.getKey() > 0 && e.getValue() >= 1 && e.getValue() <= 5);
        }
    }

    record Scope(Request request, Role role, boolean active, long revision, Profile profile,
                 Access selfConsent, Access evidencePolicy) {
        private boolean allows(Request bound, Instant utc) {
            return bound.equals(request) && role == Role.STUDENT && active && revision > 0
                    && selfConsent.effective(utc) && evidencePolicy.effective(utc)
                    && profile.belongsTo(bound);
        }
    }

    // The trusted source verifies the actual approvals. requirements binds the
    // reviewed job terms and both child relations, not a hash minted by this reader.
    record Receipt(long jobId, String source, String grant, String content, String release,
                   Instant released, String matchRights, String review, Instant approved, String requirements) {
        private boolean valid(long id, Instant utc) {
            return jobId == id && text(source) && text(release) && text(matchRights) && text(review)
                    && GRANT.matcher(grant).matches() && HASH.matcher(content).matches()
                    && HASH.matcher(requirements).matches()
                    && !approved.isBefore(released) && !utc.isBefore(approved);
        }
    }

    record Member(Opening opening, List<JobMajor> majors, Receipt receipt) {
        Member {
            majors = List.copyOf(majors);
        }

        private boolean valid(long id, Instant utc) {
            if (id <= 0 || opening.jobId() != id || !text(opening.title()) || !text(opening.companyName())
                    || !receipt.valid(id, utc)) return false;
            // Opening enforces distinct skill ids, levels, importance and weight.
            for (var s : opening.skills()) {
                if (s.jobId() != id || s.skillId() <= 0 || !text(s.skillName())) return false;
            }
            var seen = new HashSet<Long>();
            for (var m : majors) {
                if (m.jobId() != id || m.majorId() <= 0 || !seen.add(m.majorId())
                        || !text(m.majorName()) || !text(m.majorCategory()) || m.requirementType() == null) return false;
            }
            return true;
        }
    }

    record Facts(Scope scope, Map<Long, Member> allMatches) {
        Facts {
            allMatches = Map.copyOf(allMatches);
        }
    }

    record Frame(long snapshotSerial, Instant utc, boolean complete, Facts facts) {
        private boolean valid(Request bound) {
            if (!complete || snapshotSerial <= 0 || utc == null || !facts.scope.allows(bound, utc)) return false;
            return facts.allMatches.entrySet().stream().allMatch(e -> e.getValue().valid(e.getKey(), utc));
        }
    }

    /**
     * Each call must obtain one independent, complete, jointly authorized read of
     * identity, policy, self-ratings and unpaged matching rights. Authorize before
     * reading the profile. Advance the request-local serial only for a fresh read,
     * never for another clock tick on a retained transaction or cached snapshot.
     * Two equal observations cannot rule out a revoke/restore between reads or
     * a revocation after the final read. Neither timestamps nor counters are authentication.
     */
    interface Source {
        Frame readFresh() throws Exception;
    }

    record RequestBoundSource(Request bound, Source source) {}

    record Interval(double lower, double upper) {}
    record Row(long jobId, String title, String companyName, int required, int met, int below,
               int unknown, Optional<Interval> interval) {
        private static Row project(Assessment a) {
            var job = a.opening();
            return new Row(job.jobId(), job.title(), job.companyName(), a.required(), a.met(),
                    a.required() - a.met() - a.unknown(), a.unknown(),
                    a.range().map(r -> new Interval(r.lower(), r.upper())));
        }
    }

    private final RequestBoundSource input;

    SelectedMatchPreview(RequestBoundSource input) {
        this.input = input;
    }

    /** Empty means unavailable as a batch; do not distinguish missing, denied or stale rows. */
    List<Row> compare(List<Long> selectedIds) {
        try {
            if (selectedIds == null || selectedIds.size() > 3) return List.of(); // bound the copy
            List<Long> ids = List.copyOf(selectedIds);
            if (ids.size() < 2 || ids.size() > 3 || ids.stream().anyMatch(id -> id <= 0)
                    || new HashSet<>(ids).size() != ids.size() || !input.bound.valid()) return List.of();

            Frame first = input.source.readFresh();
            if (!first.valid(input.bound)) return List.of();
            var matches = first.facts.allMatches;
            if (!matches.keySet().containsAll(ids)) return List.of();

            // Job frequency depends on ALL eligible jobs, including those with no skills.
            var full = matches.values().stream().map(Member::opening).toList();
            var selected = new HashMap<Long, Row>();
            for (var a : EvidenceRanker.rank(first.facts.scope.profile.selfRatings, full)) {
                long id = a.opening().jobId();
                if (ids.contains(id)) selected.put(id, Row.project(a));
            }

            Frame last = input.source.readFresh();
            if (!last.valid(input.bound) || last.snapshotSerial <= first.snapshotSerial
                    || !last.utc.isAfter(first.utc) || !first.facts.equals(last.facts)
                    || selected.size() != ids.size()) return List.of();
            return ids.stream().map(selected::get).toList();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return List.of();
        } catch (Exception unavailable) {
            // Never forward dependency messages, partial results or prior previews.
            return List.of();
        }
    }

    private static boolean text(String value) {
        return value != null && !value.isBlank();
    }
}
