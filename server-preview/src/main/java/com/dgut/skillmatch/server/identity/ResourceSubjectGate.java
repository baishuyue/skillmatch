package com.dgut.skillmatch.server.identity;

import com.nimbusds.jose.util.Base64URL;
import com.nimbusds.jose.util.JSONObjectUtils;
import com.nimbusds.jwt.SignedJWT;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.MappedJwtClaimSetConverter;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.BearerTokenAuthenticationToken;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationProvider;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.security.interfaces.RSAPublicKey;
import java.text.ParseException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;

import static com.dgut.skillmatch.server.identity.ScopeReader.*;

/** A single pinned synthetic trust domain. No discovery, request-supplied keys or fallback provider. */
final class ResourceSubjectGate {
    private static final String ISSUER = "https://issuer.skillmatch.invalid/";
    private static final String AUDIENCE = "urn:skillmatch:preview";
    private static final String CLIENT = "skillmatch-desktop-preview";
    private static final String SCOPE = "skillmatch:self:compare";
    private static final Map<String, String> HEADER = Map.of(
            "typ", "at+jwt", "alg", "RS256", "kid", "preview-key");
    private static final Duration MAX_LIFETIME = Duration.ofMinutes(5);

    private final ProviderManager provider;
    private final Clock clock;

    ResourceSubjectGate(RSAPublicKey publicKey, Clock clock) {
        if (publicKey.getModulus().bitLength() < 2048) throw new IllegalArgumentException("key size");
        this.clock = clock;
        var decoder = NimbusJwtDecoder.withPublicKey(publicKey)
                .signatureAlgorithm(SignatureAlgorithm.RS256)
                .validateType(false) // default expects JWT; require RFC 9068 instead, plus exact HEADER
                .build();
        var standard = MappedJwtClaimSetConverter.withDefaults(Map.of());
        decoder.setClaimSetConverter(claims -> {
            // Executed after Nimbus verifies the signature, before Spring's fallback
            // iat = exp - 1s or its URL, string and collection conversions.
            if (!ISSUER.equals(claims.get("iss")) || !List.of(AUDIENCE).equals(claims.get("aud"))
                    || !CLIENT.equals(claims.get("client_id")) || !SCOPE.equals(claims.get("scope"))
                    || !identifier(claims.get("sub")) || !identifier(claims.get("jti"))
                    || !(claims.get("iat") instanceof Date) || !(claims.get("exp") instanceof Date)
                    || (claims.containsKey("nbf") && !(claims.get("nbf") instanceof Date))
                    || claims.containsKey("scp") || claims.containsKey("act") || claims.containsKey("may_act")) {
                throw new BadJwtException("invalid preview credential");
            }
            return standard.convert(claims);
        });
        // Both default time validators use the system clock with skew. Replace both;
        // retain the other standard access-token checks, then enforce exclusive expiry.
        var timestamps = new JwtTimestampValidator(Duration.ZERO);
        timestamps.setClock(clock);
        timestamps.setAllowEmptyExpiryClaim(false);
        decoder.setJwtValidator(JwtValidators.createAtJwtValidator()
                .issuer(ISSUER).audience(AUDIENCE).clientId(CLIENT)
                .validators(checks -> {
                    checks.put("exp", timestamps);
                    checks.put("iat", new JwtClaimValidator<Instant>("iat",
                            issued -> issued != null && !issued.isAfter(clock.instant())));
                }).build());
        this.provider = new ProviderManager(new JwtAuthenticationProvider(decoder));
    }

    Verified authenticate(String compact) {
        if (compact == null || compact.length() > 8192) throw invalid();
        var result = provider.authenticate(new BearerTokenAuthenticationToken(compact));
        if (!(result instanceof JwtAuthenticationToken authenticated) || !authenticated.isAuthenticated()) {
            throw invalid();
        }
        var jwt = authenticated.getToken();
        if (!HEADER.equals(jwt.getHeaders())) throw invalid();
        checkWireTypes(jwt);
        var proof = new Verified(jwt);
        proof.checkTime(clock.instant());
        return proof;
    }

    // Nimbus itself accepts numeric subjects as strings and parses NumericDate.
    // Check the original JSON types on the *already authenticated* compact JWT.
    // This projection may veto a result, never supply a principal or an authority.
    private static void checkWireTypes(Jwt jwt) {
        try {
            var parts = SignedJWT.parse(jwt.getTokenValue()).getParsedParts();
            var raw = strictObject(parts[1]);
            if (!HEADER.equals(strictObject(parts[0])) || !jwt.getSubject().equals(raw.get("sub"))
                    || !epochSeconds(raw.get("iat"), jwt.getIssuedAt())
                    || !epochSeconds(raw.get("exp"), jwt.getExpiresAt())
                    || (raw.containsKey("nbf") && !epochSeconds(raw.get("nbf"), jwt.getNotBefore()))) {
                throw invalid();
            }
        } catch (ParseException malformed) {
            throw invalid();
        }
    }

    // Deliberately narrow synthetic wire profile: no lost keys, repeated names
    // (including null), alternative escapes or insignificant whitespace. This
    // checks only two JSON objects, never the signature or a reconstructed JWT.
    static Map<String, Object> strictObject(Base64URL encoded) throws ParseException {
        var object = JSONObjectUtils.parse(encoded.decodeToString());
        if (object == null || !Base64URL.encode(JSONObjectUtils.toJSONString(object)).equals(encoded)) {
            throw invalid();
        }
        return object;
    }

    private static boolean epochSeconds(Object raw, Instant normalized) {
        return raw instanceof Long seconds && normalized != null && normalized.getEpochSecond() == seconds;
    }

    // A TokenRef is a lookup key, not a bearer credential. It cannot enter this proof constructor.
    static final class Verified {
        private final TokenRef key;

        private Verified(Jwt jwt) {
            var lifetime = Duration.between(jwt.getIssuedAt(), jwt.getExpiresAt());
            if (lifetime.isNegative() || lifetime.isZero() || lifetime.compareTo(MAX_LIFETIME) > 0) throw invalid();
            key = new TokenRef(new Subject(ISSUER, jwt.getSubject()), CLIENT, jwt.getId(),
                    jwt.getIssuedAt(), jwt.getNotBefore(), jwt.getExpiresAt());
        }

        TokenRef key() {
            return key;
        }

        void checkTime(Instant now) {
            if (now.isBefore(key.issued()) || !now.isBefore(key.expires())
                    || (key.notBefore() != null && now.isBefore(key.notBefore()))) throw invalid();
        }
    }

    private static boolean identifier(Object value) {
        return value instanceof String text && !text.isBlank() && text.equals(text.strip())
                && text.codePoints().noneMatch(Character::isISOControl);
    }

    private static BadJwtException invalid() {
        return new BadJwtException("invalid preview credential");
    }
}
