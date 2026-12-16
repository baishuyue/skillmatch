package com.dgut.skillmatch.server.identity;

import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.Date;

/** One ephemeral test issuer per JVM. Never persists signing material or compact tokens. */
public final class OfflineIssuer {
    private OfflineIssuer() {}

    public static final Instant START = Instant.parse("2026-03-01T00:00:00Z");
    private static final KeyPair PAIR = generate();
    public static final RSAPublicKey PUBLIC = (RSAPublicKey) PAIR.getPublic();

    static KeyPair generate() {
        try {
            var generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (Exception unavailable) {
            throw new AssertionError("test key unavailable");
        }
    }

    static JWSHeader.Builder header() {
        return new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("preview-key")
                .type(new JOSEObjectType("at+jwt"));
    }

    static JWTClaimsSet.Builder claims() {
        return new JWTClaimsSet.Builder()
                .issuer("https://issuer.skillmatch.invalid/").audience("urn:skillmatch:preview")
                .claim("client_id", "skillmatch-desktop-preview").claim("scope", "skillmatch:self:compare")
                .subject("student-A").jwtID("test-reference-A")
                .issueTime(Date.from(START)).notBeforeTime(Date.from(START))
                .expirationTime(Date.from(START.plusSeconds(120)));
    }

    public static String issue() {
        return issue(header(), claims());
    }

    /** The integration fixture registers the same UTC second before signing. */
    public static String issueAt(Instant issued, String tokenRef) {
        return issue(header(), claims().jwtID(tokenRef).issueTime(Date.from(issued))
                .notBeforeTime(Date.from(issued)).expirationTime(Date.from(issued.plusSeconds(120))));
    }

    public static String issueWithUnrelatedProfileClaims() {
        return issue(header(), claims().claim("role", "ADMIN").claim("profileId", 999)
                .claim("tenantId", 9).claim("userId", 99));
    }

    static String issue(JWSHeader.Builder header, JWTClaimsSet.Builder claims) {
        try {
            var access = new SignedJWT(header.build(), claims.build());
            access.sign(new RSASSASigner(PAIR.getPrivate()));
            return access.serialize();
        } catch (Exception invalidFixture) {
            throw new AssertionError("test signing failed");
        }
    }
}
