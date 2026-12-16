package com.dgut.skillmatch.server.identity;

import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.util.Base64URL;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.Date;
import java.util.List;

import static com.dgut.skillmatch.server.identity.OfflineIssuer.*;
import static org.junit.jupiter.api.Assertions.*;

class ResourceSubjectGateTest {
    private static final Clock CLOCK = Clock.fixed(START, ZoneOffset.UTC);

    private static void denied(RSAPublicKey key, String credential) {
        ScopeReader<Long> noRead = new ScopeReader<>() {
            @Override public List<Registration> registrations(TokenRef verifiedKey) { throw new AssertionError(); }
            @Override public Snapshot<Long> readFresh(TokenRef verifiedKey) { throw new AssertionError(); }
            @Override public Approval approvalOf(Long member) { throw new AssertionError(); }
        };
        var guard = new SelfScopeGuard<Long, Long>(key, CLOCK, noRead,
                (bound, source, selected) -> { throw new AssertionError(); }, Long::longValue);
        assertTrue(guard.compare(credential, List.of(101L, 102L)).isEmpty());
    }

    @Test
    void realProviderYieldsOnlyLookupReferenceAndValidatesTheClockAgain() {
        var proof = new ResourceSubjectGate(PUBLIC, CLOCK).authenticate(issue());
        var key = proof.key();
        assertEquals("student-A", key.subject().subject());
        assertEquals("TokenRef[redacted]", key.toString());
        assertEquals("Subject[redacted]", key.subject().toString());
        proof.checkTime(START.plusSeconds(120).minusNanos(1));
        assertThrows(RuntimeException.class, () -> proof.checkTime(START.plusSeconds(120)));
    }

    @Test
    void strictSyntheticJsonRefusesRepeatedObjectNamesEvenAfterNull() {
        for (String object : List.of("{\"flag\":1,\"flag\":2}", "{\"flag\":null,\"flag\":2}")) {
            assertThrows(Exception.class, () -> ResourceSubjectGate.strictObject(Base64URL.encode(object)));
        }
    }

    @Test
    void validAtMaximumLifetimeWithoutOptionalNotBefore() {
        var credential = issue(header(), claims().notBeforeTime(null)
                .expirationTime(Date.from(START.plusSeconds(300))));
        var proof = new ResourceSubjectGate(PUBLIC, CLOCK).authenticate(credential);
        assertNull(proof.key().notBefore());
    }

    @Test
    void missingCredentialOrUnregisteredEphemeralPublicKeyDoesNotReachLookup() {
        denied(PUBLIC, null);
        denied((RSAPublicKey) generate().getPublic(), issue());
    }

    @ParameterizedTest
    @ValueSource(strings = {"iss", "sub", "aud", "client_id", "scope", "jti", "iat", "exp"})
    void requiredFieldsCannotBeSynthesizedByTheConverter(String field) {
        denied(PUBLIC, issue(header(), claims().claim(field, null)));
    }

    enum Mismatch {
        ISSUER, AUDIENCE, ADDITIONAL_AUDIENCE, CLIENT, SCOPE, SCOPE_TYPE, AMBIGUOUS_SCOPE,
        EMPTY_SUBJECT, PADDED_ID, NON_STRING_SUBJECT, BOOLEAN_SUBJECT, NON_STRING_JTI,
        STRING_EXPIRY, FRACTIONAL_EXPIRY, DELEGATION, TYPE,
        KEY_ID, MISSING_KEY_ID, ALGORITHM, NOT_YET_ISSUED, NOT_YET_VALID, EXPIRED, TOO_LONG
    }

    @ParameterizedTest
    @EnumSource(Mismatch.class)
    void contractMismatchCannotReadTheDirectory(Mismatch mismatch) {
        var h = header();
        var c = claims();
        switch (mismatch) {
            case ISSUER -> c.issuer("https://issuer.skillmatch.invalid");
            case AUDIENCE -> c.audience("another-api");
            case ADDITIONAL_AUDIENCE -> c.audience(List.of("urn:skillmatch:preview", "another-api"));
            case CLIENT -> c.claim("client_id", "another-client");
            case SCOPE -> c.claim("scope", "read");
            case SCOPE_TYPE -> c.claim("scope", List.of("skillmatch:self:compare"));
            case AMBIGUOUS_SCOPE -> c.claim("scp", "other");
            case EMPTY_SUBJECT -> c.subject(" ");
            case PADDED_ID -> c.jwtID("test-reference-A ");
            case NON_STRING_SUBJECT -> c.claim("sub", 7);
            case BOOLEAN_SUBJECT -> c.claim("sub", false);
            case STRING_EXPIRY -> c.claim("exp", Long.toString(START.plusSeconds(120).getEpochSecond()));
            case FRACTIONAL_EXPIRY -> c.claim("exp", START.plusSeconds(120).getEpochSecond() + 0.5);
            case NON_STRING_JTI -> c.claim("jti", 7);
            case DELEGATION -> c.claim("act", "service");
            case TYPE -> h.type(new JOSEObjectType("JWT"));
            case KEY_ID -> h.keyID("another-key");
            case MISSING_KEY_ID -> h.keyID(null);
            case ALGORITHM -> h = new JWSHeader.Builder(JWSAlgorithm.RS384)
                    .keyID("preview-key").type(new JOSEObjectType("at+jwt"));
            case NOT_YET_ISSUED -> c.issueTime(Date.from(START.plusSeconds(1)));
            case NOT_YET_VALID -> c.notBeforeTime(Date.from(START.plusSeconds(1)));
            case EXPIRED -> c.issueTime(Date.from(START.minusSeconds(1)))
                    .notBeforeTime(Date.from(START.minusSeconds(1))).expirationTime(Date.from(START));
            case TOO_LONG -> c.expirationTime(Date.from(START.plusSeconds(301)));
        }
        denied(PUBLIC, issue(h, c));
    }
}
