package com.dgut.skillmatch.server.identity;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.SecurityContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.server.authorization.InMemoryOAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.config.annotation.web.configuration.OAuth2AuthorizationServerConfiguration;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.authorization.client.InMemoryRegisteredClientRepository;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.config.annotation.web.configurers.oauth2.server.authorization.OAuth2AuthorizationServerConfigurer;
import org.springframework.security.oauth2.server.authorization.settings.AuthorizationServerSettings;
import org.springframework.security.oauth2.server.authorization.settings.ClientSettings;
import org.springframework.security.oauth2.server.authorization.settings.TokenSettings;
import org.springframework.security.oauth2.server.authorization.token.JwtEncodingContext;
import org.springframework.security.oauth2.server.authorization.token.OAuth2TokenCustomizer;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.www.BasicAuthenticationFilter;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static com.dgut.skillmatch.server.identity.ScopeReader.*;

/** Private test process: real SAS endpoints, in-memory learner and issuer-side enrollment. */
@SpringBootConfiguration
@EnableAutoConfiguration
class ProofIssuer {
    static final String CLIENT = "skillmatch-desktop-preview";
    static final String AUDIENCE = "urn:skillmatch:preview";
    static final String COMPARE = "skillmatch:self:compare";
    static final String KID = "preview-key";
    static final String LEARNER = "fixture-learner";
    static final Duration TTL = Duration.ofMinutes(2);
    enum Mode { EXACT, OTHER_AUDIENCE, OTHER_CLIENT, SAVE_FAILURE }

    @Bean
    InMemoryUserDetailsManager students(@Value("${proof.student-password}") String password) {
        return new InMemoryUserDetailsManager(User.withUsername(LEARNER)
                .password("{noop}" + password).roles("SYNTHETIC").build());
    }

    @Bean
    SecurityFilterChain endpoints(HttpSecurity http, InMemoryUserDetailsManager students, Registry directory) throws Exception {
        // The learner authenticates to the issuer over its local private TLS channel.
        // No client secret or authorization header is used at the token endpoint.
        var login = new BasicAuthenticationFilter(new ProviderManager(new DaoAuthenticationProvider(students)));
        var sas = new OAuth2AuthorizationServerConfigurer();
        http.securityMatcher(sas.getEndpointsMatcher())
                .with(sas, config -> config.oidc(Customizer.withDefaults()))
                .authorizeHttpRequests(requests -> requests.anyRequest().authenticated())
                .addFilterAfter(login, org.springframework.security.web.context.SecurityContextHolderFilter.class)
                .addFilterBefore(new OncePerRequestFilter() {
                    @Override protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                            FilterChain chain) throws IOException, ServletException {
                        if (request.getRequestURI().equals("/.well-known/openid-configuration")) {
                            directory.metadataReads.incrementAndGet();
                        }
                        if (request.getRequestURI().equals("/oauth2/jwks")) {
                            directory.keyReads.incrementAndGet();
                            // The official JWK filter uses Servlet getWriter; set its wire charset
                            // before it commits the response. No change to payload or endpoint.
                            response.setCharacterEncoding("UTF-8");
                        }
                        chain.doFilter(request, response);
                    }
                }, org.springframework.security.web.context.SecurityContextHolderFilter.class);
        return http.build();
    }

    @Bean
    AuthorizationServerSettings authorizationServerSettings(@Value("${proof.issuer}") String issuer) {
        return AuthorizationServerSettings.builder().issuer(issuer).build();
    }

    @Bean
    InMemoryRegisteredClientRepository clients(@Value("${proof.redirect}") String redirect) {
        return new InMemoryRegisteredClientRepository(RegisteredClient.withId("synthetic-public-only")
                .clientId(CLIENT).clientAuthenticationMethod(ClientAuthenticationMethod.NONE)
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .redirectUri(redirect).scope("openid").scope(COMPARE)
                .clientSettings(ClientSettings.builder().requireProofKey(true)
                        .requireAuthorizationConsent(false).build())
                .tokenSettings(TokenSettings.builder().accessTokenTimeToLive(TTL).build())
                .build());
    }

    @Bean
    JWKSource<SecurityContext> keyMaterial() throws Exception {
        var g = KeyPairGenerator.getInstance("RSA");
        g.initialize(2048);
        var pair = g.generateKeyPair();
        var rsa = new RSAKey.Builder((RSAPublicKey) pair.getPublic()).privateKey((RSAPrivateKey) pair.getPrivate())
                .keyID(KID).keyUse(KeyUse.SIGNATURE).algorithm(JWSAlgorithm.RS256).build();
        var keySet = new JWKSet(rsa);
        return (selector, context) -> selector.select(keySet);
    }

    @Bean
    JwtDecoder jwtDecoder(JWKSource<SecurityContext> key) {
        return OAuth2AuthorizationServerConfiguration.jwtDecoder(key);
    }

    @Bean
    OAuth2TokenCustomizer<JwtEncodingContext> accessClaims(Registry registry) {
        return context -> {
            if (!OAuth2TokenType.ACCESS_TOKEN.equals(context.getTokenType())) return;
            var mode = registry.mode.get();
            var issued = Instant.now().truncatedTo(ChronoUnit.SECONDS);
            context.getJwsHeader().type("at+jwt").keyId(KID);
            context.getClaims()
                    .audience(List.of(mode == Mode.OTHER_AUDIENCE ? "urn:synthetic:other" : AUDIENCE))
                    .claim("client_id", mode == Mode.OTHER_CLIENT ? "synthetic-other-client"
                            : context.getRegisteredClient().getClientId())
                    .claim("scope", String.join(" ", new TreeSet<>(context.getAuthorizedScopes())))
                    .issuedAt(issued).notBefore(issued).expiresAt(issued.plus(TTL));
        };
    }

    @Bean
    Registry registry(@Value("${proof.issuer}") String issuer) { return new Registry(issuer); }

    @Bean
    OAuth2AuthorizationService authorizationService(Registry registry) {
        var memory = new InMemoryOAuth2AuthorizationService();
        return new OAuth2AuthorizationService() {
            @Override public void save(OAuth2Authorization authorization) {
                memory.save(authorization);
                var access = authorization.getAccessToken();
                if (AuthorizationGrantType.AUTHORIZATION_CODE.equals(authorization.getAuthorizationGrantType())
                        && access != null && !access.isInvalidated()) {
                    try {
                        registry.beforeReturn(authorization);
                    } catch (RuntimeException unavailable) {
                        memory.remove(authorization);
                        throw unavailable;
                    }
                }
            }
            @Override public void remove(OAuth2Authorization grant) { memory.remove(grant); }
            @Override public OAuth2Authorization findById(String id) { return memory.findById(id); }
            @Override public OAuth2Authorization findByToken(String token, OAuth2TokenType type) {
                return memory.findByToken(token, type);
            }
        };
    }

    static final class Registry {
        final AtomicInteger metadataReads = new AtomicInteger();
        final AtomicInteger keyReads = new AtomicInteger();
        final AtomicReference<Mode> mode = new AtomicReference<>(Mode.EXACT);
        final ConcurrentHashMap<TokenRef, Registration> records = new ConcurrentHashMap<>();
        final Set<String> finalized = ConcurrentHashMap.newKeySet();
        final Subject enrolled;
        final Binding owner = new Binding(7, 2, 1, 3, 71, 5, 5);
        final Instant enrolledAt = Instant.now().minusSeconds(10);

        Registry(String issuer) { this.enrolled = new Subject(issuer, LEARNER); }

        void beforeReturn(OAuth2Authorization grant) {
            var signedClaims = grant.getAccessToken().getClaims(); // official SAS stores actual Jwt claims
            if (signedClaims == null || !enrolled.issuer().equals(String.valueOf(signedClaims.get("iss")))
                    || !enrolled.subject().equals(signedClaims.get("sub"))
                    || !enrolled.subject().equals(grant.getPrincipalName())
                    || !List.of(AUDIENCE).equals(signedClaims.get("aud"))
                    || !CLIENT.equals(signedClaims.get("client_id"))
                    || !("openid " + COMPARE).equals(signedClaims.get("scope"))) return;
            if (mode.get() == Mode.SAVE_FAILURE) {
                throw new org.springframework.security.oauth2.core.OAuth2AuthenticationException("server_error");
            }
            var ref = new TokenRef(enrolled, CLIENT, (String) signedClaims.get("jti"),
                    (Instant) signedClaims.get("iat"), (Instant) signedClaims.get("nbf"),
                    (Instant) signedClaims.get("exp"));
            if (ref.tokenId() == null || ref.issued().isBefore(enrolledAt)
                    || !finalized.add(grant.getId())
                    || records.putIfAbsent(ref, new Registration(ref, "synthetic-interaction", owner,
                            Flow.INTERACTIVE_SELF, Purpose.SELF_SKILL_COMPARE, true, enrolledAt,
                            ref.expires())) != null) {
                throw new org.springframework.security.oauth2.core.OAuth2AuthenticationException("server_error");
            }
        }

        List<Registration> registrations(TokenRef key) {
            var entry = records.get(key);
            return entry == null ? List.of() : List.of(entry);
        }
    }
}
