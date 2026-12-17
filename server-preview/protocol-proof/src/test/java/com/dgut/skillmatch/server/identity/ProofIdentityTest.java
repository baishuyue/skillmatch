package com.dgut.skillmatch.server.identity;

import com.dgut.skillmatch.recommendation.ProofComparison;
import com.nimbusds.jose.util.JSONObjectUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.cert.CertificateFactory;
import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.ToLongFunction;

import static com.dgut.skillmatch.server.identity.ProofIssuer.*;
import static com.dgut.skillmatch.server.identity.ScopeReader.*;
import static org.junit.jupiter.api.Assertions.*;

class ProofIdentityTest {
    private static final String BOTH = "openid " + COMPARE;
    private static ConfigurableApplicationContext context;
    private static HttpClient http;
    private static RSAPublicKey signingKey;
    private static Registry directory;
    private static int port;
    private static String issuer;
    private static String redirect;
    private static String password;

    @BeforeAll
    static void start() throws Exception {
        ProofComparison.requireProductJars();
        var gateJar = Path.of(ResourceSubjectGate.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        assertEquals(Path.of(System.getProperty("proof.identity")).toRealPath(), gateJar.toRealPath());
        var p12 = Path.of(System.getProperty("proof.p12")).toRealPath();
        var ca = Path.of(System.getProperty("proof.trust")).toRealPath();
        var trustStore = KeyStore.getInstance(KeyStore.getDefaultType());
        trustStore.load(null);
        try (var f = Files.newInputStream(ca)) {
            trustStore.setCertificateEntry("proof-ca", CertificateFactory.getInstance("X.509").generateCertificate(f));
        }
        var trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trust.init(trustStore);
        var tls = SSLContext.getInstance("TLS");
        tls.init(null, trust.getTrustManagers(), null);
        try (var available = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            port = available.getLocalPort();
        }
        issuer = ResourceSubjectGate.proofIssuer(port);
        redirect = issuer + "/synthetic-callback";
        password = UUID.randomUUID().toString();
        context = new SpringApplicationBuilder(ProofIssuer.class)
                .run("--server.address=127.0.0.1", "--server.port=" + port,
                        "--server.ssl.enabled=true", "--server.ssl.key-store=" + p12.toUri(),
                        "--server.ssl.key-store-password=fixture-only", "--server.ssl.key-store-type=PKCS12",
                        "--proof.issuer=" + issuer, "--proof.redirect=" + redirect,
                        "--proof.student-password=" + password,
                        "--spring.main.banner-mode=off", "--spring.config.location=optional:" + p12.getParent().toUri(),
                        "--spring.jmx.enabled=false", "--logging.level.root=OFF", "--server.tomcat.accesslog.enabled=false");
        directory = context.getBean(Registry.class);
        signingKey = PinnedProofDiscovery.discover(port, tls);
        http = PinnedProofDiscovery.directClient(tls);
        assertEquals(1, directory.metadataReads.get());
        assertEquals(1, directory.keyReads.get());
        assertThrows(Exception.class, () -> PinnedProofDiscovery.discover(port, SSLContext.getDefault()));
    }

    @AfterAll
    static void shutdown() {
        if (http != null) http.shutdownNow();
        if (context != null) context.close();
        if (directory != null && http != null) {
            assertEquals(1, directory.metadataReads.get());
            assertEquals(1, directory.keyReads.get());
        }
    }

    private static String encode(String value) { return URLEncoder.encode(value, StandardCharsets.UTF_8); }

    private static String form(Map<String, String> values) {
        return String.join("&", values.entrySet().stream()
                .map(e -> encode(e.getKey()) + "=" + encode(e.getValue())).toList());
    }

    private static String decodedQuery(URI uri, String key) {
        for (var parameter : uri.getRawQuery().split("&")) {
            var pair = parameter.split("=", 2);
            if (key.equals(pair[0]) && pair.length == 2) {
                return java.net.URLDecoder.decode(pair[1], StandardCharsets.UTF_8);
            }
        }
        return null;
    }

    private static HttpRequest.Builder request(String target) {
        return HttpRequest.newBuilder(URI.create(target)).timeout(Duration.ofSeconds(7));
    }

    private record Grant(String code, String verifier) {
        @Override public String toString() { return "Grant[redacted]"; }
    }

    private static Grant authorize(String scope) throws Exception {
        var nonce = UUID.randomUUID().toString();
        var state = UUID.randomUUID().toString();
        var verifier = UUID.randomUUID().toString() + UUID.randomUUID();
        var challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(
                MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII)));
        var permissions = form(Map.of("response_type", "code", "scope", scope, "state", state, "nonce", nonce,
                "client_id", CLIENT, "redirect_uri", redirect, "code_challenge_method", "S256",
                "code_challenge", challenge));
        String basic = Base64.getEncoder().encodeToString((LEARNER + ":" + password).getBytes(StandardCharsets.UTF_8));
        var response = PinnedProofDiscovery.bounded(http, request(issuer + "/oauth2/authorize?" + permissions)
                .header("Authorization", "Basic " + basic).GET().build(), 16 * 1024);
        assertEquals(302, response.statusCode());
        var location = response.headers().firstValue("location").orElseThrow();
        assertTrue(location.startsWith(redirect + "?"));
        var uri = URI.create(location);
        assertTrue(state.equals(decodedQuery(uri, "state")) && decodedQuery(uri, "code") != null);
        return new Grant(decodedQuery(uri, "code"), verifier);
    }

    private static HttpResponse<byte[]> exchange(Grant grant, String verifier) throws Exception {
        var body = form(Map.of("client_id", CLIENT, "code", grant.code(), "redirect_uri", redirect,
                "grant_type", "authorization_code", "code_verifier", verifier));
        return PinnedProofDiscovery.bounded(http, request(issuer + "/oauth2/token")
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(), 16 * 1024);
    }

    private static Map<String, Object> json(HttpResponse<byte[]> response) throws Exception {
        return JSONObjectUtils.parse(new String(response.body(), StandardCharsets.UTF_8));
    }

    private static Map<String, Object> tokens(String scopes, Mode mode) throws Exception {
        directory.mode.set(mode);
        try {
            var grant = authorize(scopes);
            var token = exchange(grant, grant.verifier());
            assertEquals(200, token.statusCode());
            return json(token);
        } finally {
            directory.mode.set(Mode.EXACT);
        }
    }

    private static ProofComparison.Result compare(Object credential, Function<TokenRef, List<Registration>> register,
                                                  boolean revoke) {
        assertTrue(credential instanceof String);
        return ProofComparison.exercise((String) credential, new ProofComparison.Adapter() {
            @Override public <M,R> SelfScopeGuard<M,R> guard(Clock clock, ScopeReader<M> reader,
                    SelfScopeGuard.Comparison<M,R> comparison, ToLongFunction<R> job) {
                return new SelfScopeGuard<>(signingKey, clock, port, reader, comparison, job);
            }
        }, register, directory.enrolled, directory.owner, revoke);
    }

    @Test
    void officialAccessTokenReachesTwoFreshReadsAndThePackagedRanker() throws Exception {
        var before = Set.copyOf(directory.records.keySet());
        var tokens = tokens(BOTH, Mode.EXACT);
        assertEquals(before.size() + 1, directory.records.size(), "registration must exist when exchange returns");
        var newEntry = directory.records.keySet().stream().filter(ref -> !before.contains(ref)).findFirst().orElseThrow();
        var result = compare(tokens.get("access_token"), directory::registrations, false);
        assertEquals(List.of(102L, 101L), result.jobs());
        assertEquals(List.of(65.0, 65.0), result.lower());
        assertEquals(result.lower(), result.upper());
        assertEquals(List.of("jobId", "title", "companyName", "required", "met", "below", "unknown", "interval"),
                result.fields());
        assertEquals(List.of(1, 2, 2), List.of(result.lookups(), result.observations(), result.ratingReads()));
        unavailable(compare(tokens.get("access_token"), directory::registrations, true), 1, 2, 1);
        unavailable(compare(tokens.get("id_token"), directory::registrations, false), 0, 0, 0);
        assertNotNull(directory.records.remove(newEntry));
        unavailable(compare(tokens.get("access_token"), directory::registrations, false), 1, 0, 0);
    }

    private static void unavailable(ProofComparison.Result result, int lookups, int frames, int ratings) {
        assertTrue(result.jobs().isEmpty() && result.lower().isEmpty() && result.upper().isEmpty());
        assertEquals(List.of(lookups, frames, ratings),
                List.of(result.lookups(), result.observations(), result.ratingReads()));
    }

    @Test
    void mismatchAndOidcOnlyAreNotMatchingAuthorization() throws Exception {
        int before = directory.records.size();
        unavailable(compare(tokens("openid", Mode.EXACT).get("access_token"), directory::registrations, false), 0, 0, 0);
        unavailable(compare(tokens(BOTH, Mode.OTHER_AUDIENCE).get("access_token"), directory::registrations, false), 0, 0, 0);
        unavailable(compare(tokens(BOTH, Mode.OTHER_CLIENT).get("access_token"), directory::registrations, false), 0, 0, 0);
        assertEquals(before, directory.records.size());
    }

    @Test
    void wrongPkceOrRegistrationFailureDoesNotIssueAToken() throws Exception {
        int before = directory.records.size();
        var grant = authorize(BOTH);
        var rejected = exchange(grant, grant.verifier() + "mismatch");
        assertEquals(400, rejected.statusCode());
        assertFalse(json(rejected).containsKey("access_token"));
        directory.mode.set(Mode.SAVE_FAILURE);
        try {
            var next = authorize(BOTH);
            var unavailable = exchange(next, next.verifier());
            assertTrue(unavailable.statusCode() >= 400);
            assertFalse(json(unavailable).containsKey("access_token"));
        } finally {
            directory.mode.set(Mode.EXACT);
        }
        assertEquals(before, directory.records.size());
    }
}
