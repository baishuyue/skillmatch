package com.dgut.skillmatch.server.identity;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Clock;
import java.time.ZoneOffset;
import java.util.List;

import static com.dgut.skillmatch.server.identity.OfflineIssuer.*;
import static org.junit.jupiter.api.Assertions.*;

class PinnedProofProfileTest {
    private static final int PORT = 49391;
    private static final String APPROVED_ISSUER = "https://127.0.0.1:49391";
    private static final String SCOPES = "openid skillmatch:self:compare";
    private static final Clock CLOCK = Clock.fixed(START, ZoneOffset.UTC);

    @ParameterizedTest
    @ValueSource(strings = {SCOPES, "skillmatch:self:compare openid"})
    void acceptsBothExactOrdersInTheNewDomainOnly(String scopes) {
        String access = issue(header(), claims().issuer(APPROVED_ISSUER).claim("scope", scopes));
        var key = new ResourceSubjectGate(PUBLIC, CLOCK, PORT).authenticate(access).key();
        assertEquals(APPROVED_ISSUER, key.subject().issuer());
        assertThrows(RuntimeException.class, () -> new ResourceSubjectGate(PUBLIC, CLOCK).authenticate(access));
    }

    @ParameterizedTest
    @ValueSource(strings = {"openid", "skillmatch:self:compare", "openid  skillmatch:self:compare",
            "openid\tskillmatch:self:compare", "openid skillmatch:self:compare openid",
            "openid skillmatch:self:compare profile", "openid skillmatch:self:Compare"})
    void rejectsMissingRepeatedExtraOrInexactScopeBeforeLookup(String scopes) {
        ScopeReader<Long> noRead = new ScopeReader<>() {
            @Override public List<Registration> registrations(TokenRef key) { throw new AssertionError(); }
            @Override public Snapshot<Long> readFresh(TokenRef key) { throw new AssertionError(); }
            @Override public Approval approvalOf(Long member) { throw new AssertionError(); }
        };
        var guard = new SelfScopeGuard<Long, Long>(PUBLIC, CLOCK, PORT, noRead,
                (bound, source, selected) -> { throw new AssertionError(); }, Long::longValue);
        assertTrue(guard.compare(issue(header(), claims().issuer(APPROVED_ISSUER).claim("scope", scopes)),
                List.of(101L, 102L)).isEmpty());
    }

    @Test
    void proofIsIsolatedFromLegacyDomainAndUnlistedIssuer() {
        var proof = new ResourceSubjectGate(PUBLIC, CLOCK, PORT);
        assertThrows(RuntimeException.class, () -> proof.authenticate(issue()));
        for (var wrong : List.of(APPROVED_ISSUER + "/", "https://localhost:49391", "https://127.0.0.1:49392")) {
            var token = issue(header(), claims().issuer(wrong).claim("scope", SCOPES));
            assertThrows(RuntimeException.class, () -> proof.authenticate(token));
        }
        assertThrows(IllegalArgumentException.class, () -> new ResourceSubjectGate(PUBLIC, CLOCK, 0));
        assertThrows(IllegalArgumentException.class, () -> new ResourceSubjectGate(PUBLIC, CLOCK, 65536));
    }
}
