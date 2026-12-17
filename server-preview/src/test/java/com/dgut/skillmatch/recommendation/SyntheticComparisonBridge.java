package com.dgut.skillmatch.recommendation;
import com.dgut.skillmatch.recommendation.SelectedMatchPreview.Member;
import com.dgut.skillmatch.recommendation.SelectedMatchPreview.Row;
import com.dgut.skillmatch.server.identity.ScopeReader.Permission;
import com.dgut.skillmatch.server.identity.SelfScopeGuard;
import java.util.List;

/** Test composition only, common to the packaged proof and the offline test suites. */
final class SyntheticComparisonBridge {
    private SyntheticComparisonBridge() {}

    private static SelectedMatchPreview.Access access(Permission p) {
        return new SelectedMatchPreview.Access(p.allowed(), p.revision(), p.from(), p.until());
    }

    // The sole bridge to the package-private M1b types. Bound comes from the
    // independent registration, never the snapshot or user-selected job ids.
    static List<Row> preview(SelfScopeGuard.Bound bound, SelfScopeGuard.Source<Member> source,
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
}
