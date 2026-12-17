package com.dgut.skillmatch.server.identity;

import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import java.io.IOException;
import java.math.BigInteger;
import java.net.CookieHandler;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.RSAPublicKeySpec;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

/** One-time public-key binding for the isolated HTTPS issuer, never an application client. */
final class PinnedProofDiscovery {
    private static final String DISCOVERY_PATH = "/.well-known/openid-configuration";
    private static final String KEYS_PATH = "/oauth2/jwks";
    private static final int MAX_BYTES = 64 * 1024;
    private static final Duration DEADLINE = Duration.ofSeconds(8);
    private static final Pattern JSON_TYPE = Pattern.compile(
            "application/(?:json|jwk-set\\+json)(?:[ \\t]*;[ \\t]*charset[ \\t]*=[ \\t]*(?:utf-8|\"utf-8\"))?",
            Pattern.CASE_INSENSITIVE);
    private static final Set<String> RSA_MEMBERS = Set.of("kty", "use", "kid", "alg", "n", "e", "key_ops");
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();

    private PinnedProofDiscovery() {}

    static RSAPublicKey discover(int port, SSLContext tls) throws IOException, InterruptedException {
        var issuer = ResourceSubjectGate.proofIssuer(port);
        var client = directClient(tls);
        try {
            var keys = verifyMetadata(port, getJson(client, URI.create(issuer + DISCOVERY_PATH)));
            return parseJwks(getJson(client, keys));
        } finally {
            // Abort an incomplete exchange instead of an unbounded graceful close.
            client.shutdownNow();
        }
    }

    static HttpClient directClient(SSLContext tls) {
        return directClient(tls, null);
    }

    static HttpClient directClient(SSLContext tls, CookieHandler cookies) {
        var ssl = new SSLParameters();
        ssl.setEndpointIdentificationAlgorithm("HTTPS");
        var builder = HttpClient.newBuilder()
                .sslContext(Objects.requireNonNull(tls))
                .sslParameters(ssl)
                .proxy(HttpClient.Builder.NO_PROXY)
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofSeconds(3))
                .version(HttpClient.Version.HTTP_1_1);
        if (cookies != null) builder.cookieHandler(cookies);
        return builder.build();
    }

    /** Body completion, not just receipt of headers, is subject to the deadline. */
    static HttpResponse<byte[]> bounded(HttpClient client, HttpRequest request, int maxBytes)
            throws IOException, InterruptedException {
        URI uri = request.uri();
        require(client.proxy().orElse(null) == HttpClient.Builder.NO_PROXY
                        && client.followRedirects() == HttpClient.Redirect.NEVER,
                "fixture HTTPS client must connect directly");
        require("https".equals(uri.getScheme()) && "127.0.0.1".equals(uri.getHost())
                        && uri.getPort() > 0 && uri.getPort() <= 65535
                        && uri.getRawUserInfo() == null && uri.getRawFragment() == null,
                "fixture HTTPS origin rejected");
        require(maxBytes > 0 && maxBytes <= MAX_BYTES, "invalid fixture body budget");
        var abandoned = new AtomicBoolean();
        var subscriber = new AtomicReference<BoundedBody>();
        var pending = client.sendAsync(request, response -> {
            var body = new BoundedBody(maxBytes);
            subscriber.set(body);
            if (abandoned.get()) body.abort();
            return body;
        });
        try {
            return pending.get(DEADLINE.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException timeout) {
            abandon(abandoned, subscriber, pending);
            throw new HttpTimeoutException("fixture HTTPS body deadline exceeded");
        } catch (InterruptedException interrupted) {
            abandon(abandoned, subscriber, pending);
            Thread.currentThread().interrupt();
            throw interrupted;
        } catch (ExecutionException unavailable) {
            // No URL, body, request headers, credentials, or dependency cause in diagnostics.
            throw new IOException("fixture HTTPS response unavailable or over budget");
        }
    }

    private static void abandon(AtomicBoolean abandoned, AtomicReference<BoundedBody> subscriber,
                                CompletableFuture<?> pending) {
        abandoned.set(true);
        var current = subscriber.get();
        if (current != null) current.abort();
        pending.cancel(true);
    }

    private static byte[] getJson(HttpClient client, URI uri) throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(uri)
                .timeout(DEADLINE)
                .header("Accept", "application/json, application/jwk-set+json")
                .header("Accept-Encoding", "identity")
                .GET().build();
        var response = bounded(client, request, MAX_BYTES);
        var types = response.headers().allValues("Content-Type");
        var codings = response.headers().allValues("Content-Encoding");
        require(response.statusCode() == 200 && response.uri().equals(uri)
                        && response.previousResponse().isEmpty()
                        && types.size() == 1 && JSON_TYPE.matcher(types.getFirst().trim()).matches()
                        && (codings.isEmpty() || (codings.size() == 1
                            && "identity".equalsIgnoreCase(codings.getFirst().trim()))),
                "fixture discovery response rejected");
        return response.body();
    }

    static URI verifyMetadata(int port, byte[] body) throws IOException {
        var issuer = ResourceSubjectGate.proofIssuer(port);
        var exactKeys = issuer + KEYS_PATH;
        var metadata = object(body);
        // A metadata-supplied URI is never interpreted or fetched. Only our own
        // known URL is used, after full literal equality, not prefix/origin alone.
        require(issuer.equals(string(metadata, "issuer")) && exactKeys.equals(string(metadata, "jwks_uri")),
                "fixture issuer or JWKS location rejected");
        return URI.create(exactKeys);
    }

    static RSAPublicKey parseJwks(byte[] body) throws IOException {
        var jwks = object(body);
        require(Set.of("keys").equals(Set.copyOf(jwks.propertyNames())), "unexpected fixture JWKS member");
        var keys = jwks.get("keys");
        require(keys != null && keys.isArray() && keys.size() == 1, "fixture JWKS must contain one key");
        var key = keys.get(0);
        require(key.isObject() && RSA_MEMBERS.containsAll(key.propertyNames())
                        && "RSA".equals(string(key, "kty"))
                        && "sig".equals(string(key, "use"))
                        && "preview-key".equals(string(key, "kid"))
                        && "RS256".equals(string(key, "alg")),
                "fixture JWKS is not the expected public signing key");
        var operations = key.get("key_ops");
        require(operations == null || (operations.isArray() && operations.size() == 1
                        && operations.get(0).isString() && "verify".equals(operations.get(0).stringValue())),
                "fixture JWKS key operation rejected");
        BigInteger modulus = unsigned(string(key, "n"));
        BigInteger exponent = unsigned(string(key, "e"));
        require(modulus.bitLength() >= 2048, "fixture RSA key is too short");
        try {
            return (RSAPublicKey) KeyFactory.getInstance("RSA").generatePublic(new RSAPublicKeySpec(modulus, exponent));
        } catch (Exception invalid) {
            throw new IOException("fixture RSA public key rejected");
        }
    }

    private static JsonNode object(byte[] body) throws IOException {
        require(body != null && body.length > 0 && body.length <= MAX_BYTES, "invalid fixture JSON size");
        var text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(body)).toString();
        try {
            var json = JSON.readTree(text);
            require(json != null && json.isObject(), "fixture JSON must be an object");
            return json;
        } catch (RuntimeException invalid) {
            throw new IOException("invalid fixture JSON");
        }
    }

    private static String string(JsonNode object, String name) throws IOException {
        var value = object.get(name);
        require(value != null && value.isString(), "missing or mistyped fixture JSON member");
        return value.stringValue();
    }

    /** RFC 7518 Base64urlUInt: shortest unsigned, canonical unpadded encoding. */
    private static BigInteger unsigned(String wire) throws IOException {
        byte[] decoded;
        try {
            decoded = Base64.getUrlDecoder().decode(wire);
        } catch (IllegalArgumentException invalid) {
            throw new IOException("invalid fixture RSA integer");
        }
        require(decoded.length > 0 && decoded[0] != 0
                        && Base64.getUrlEncoder().withoutPadding().encodeToString(decoded).equals(wire),
                "noncanonical fixture RSA integer");
        return new BigInteger(1, decoded);
    }

    private static void require(boolean condition, String message) throws IOException {
        if (!condition) throw new IOException(message);
    }

    private static final class BoundedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final CompletableFuture<byte[]> body = new CompletableFuture<>();
        private final byte[] bytes;
        private volatile Flow.Subscription subscription;
        private int used;

        private BoundedBody(int limit) {
            bytes = new byte[limit];
        }

        @Override
        public CompletionStage<byte[]> getBody() {
            return body;
        }

        @Override
        public void onSubscribe(Flow.Subscription value) {
            subscription = value;
            if (body.isDone()) value.cancel();
            else value.request(1);
        }

        private void abort() {
            body.completeExceptionally(new IOException("fixture HTTPS body cancelled"));
            var current = subscription;
            if (current != null) current.cancel();
        }

        @Override
        public void onNext(List<ByteBuffer> buffers) {
            if (body.isDone()) return;
            for (var buffer : buffers) {
                int count = buffer.remaining();
                if (count > bytes.length - used) {
                    subscription.cancel();
                    body.completeExceptionally(new IOException("fixture HTTPS body exceeds budget"));
                    return;
                }
                buffer.get(bytes, used, count);
                used += count;
            }
            if (!body.isDone()) subscription.request(1);
        }

        @Override
        public void onComplete() {
            body.complete(java.util.Arrays.copyOf(bytes, used));
        }

        @Override
        public void onError(Throwable failure) {
            body.completeExceptionally(new IOException("fixture HTTPS body unavailable"));
        }
    }
}
