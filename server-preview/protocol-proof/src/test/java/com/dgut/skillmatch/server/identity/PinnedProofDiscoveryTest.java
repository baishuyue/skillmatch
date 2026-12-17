package com.dgut.skillmatch.server.identity;

import java.io.IOException;
import java.math.BigInteger;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPublicKey;
import java.util.Arrays;
import java.util.Base64;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PinnedProofDiscoveryTest {
    private static final int PORT = 59921;
    private static final String ISSUER = ResourceSubjectGate.proofIssuer(PORT);
    private static final String KEYS = ISSUER + "/oauth2/jwks";

    @Test
    void exactExpectedLocationsBindBeforeAnyKeyRead() throws Exception {
        assertEquals(URI.create(KEYS), PinnedProofDiscovery.verifyMetadata(PORT,
                bytes(metadata(ISSUER, KEYS))));
        for (String wrongLocation : new String[] {
                ISSUER + "/other", KEYS + "?snapshot=1", KEYS + "#different",
                "https://localhost:" + PORT + "/oauth2/jwks",
                "https://127.0.0.1:" + (PORT + 1) + "/oauth2/jwks",
                "http://127.0.0.1:" + PORT + "/oauth2/jwks"}) {
            assertThrows(IOException.class, () -> PinnedProofDiscovery.verifyMetadata(PORT,
                    bytes(metadata(ISSUER, wrongLocation))));
        }
        assertThrows(IOException.class, () -> PinnedProofDiscovery.verifyMetadata(PORT,
                bytes(metadata(ISSUER + "/", KEYS))));
    }

    @Test
    void metadataRejectsDuplicatesTrailingDataWrongTypesAndExcessBytes() {
        var good = metadata(ISSUER, KEYS);
        for (String bad : new String[] {
                good + " {}",
                good.replace("\"issuer\":", "\"issuer\":null,\"issuer\":"),
                good.replace("\"jwks_uri\":\"" + KEYS + "\"", "\"jwks_uri\":[\"" + KEYS + "\"]")}) {
            assertThrows(IOException.class, () -> PinnedProofDiscovery.verifyMetadata(PORT, bytes(bad)));
        }
        assertThrows(IOException.class, () -> PinnedProofDiscovery.verifyMetadata(PORT, new byte[65537]));
        assertThrows(IOException.class, () -> PinnedProofDiscovery.verifyMetadata(PORT,
                new byte[] {(byte) 0xc3, (byte) 0x20}));
    }

    @Test
    void bindsOnlyOneApprovedPublicRsaVerificationKey() throws Exception {
        var generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        var publicKey = (RSAPublicKey) generator.generateKeyPair().getPublic();
        var member = keyObject(publicKey);
        assertEquals(publicKey, PinnedProofDiscovery.parseJwks(bytes(keySet(member))));
        assertEquals(publicKey, PinnedProofDiscovery.parseJwks(bytes(keySet(
                member.replace("\"n\":", "\"key_ops\":[\"verify\"],\"n\":")))));
        for (String bad : new String[] {
                keySet(member + "," + member), keySet(member) + " {}",
                keySet(member.replace("\"n\":", "\"n\":null,\"n\":")),
                keySet(member.replace("\"n\":", "\"d\":\"dummy\",\"n\":")),
                keySet(member.replace("\"n\":", "\"key_ops\":[\"sign\"],\"n\":")),
                keySet(member.replace("preview-key", "untrusted-key")),
                keySet(member.replace("\"sig\"", "\"enc\"")),
                keySet(member.replace("\"RS256\"", "\"RS512\"")),
                keySet(member.replace("\"e\":\"AQAB\"", "\"e\":\"AAEAAQ\""))}) {
            assertThrows(IOException.class, () -> PinnedProofDiscovery.parseJwks(bytes(bad)));
        }
        generator.initialize(1024);
        var shortKey = (RSAPublicKey) generator.generateKeyPair().getPublic();
        assertThrows(IOException.class, () -> PinnedProofDiscovery.parseJwks(bytes(keySet(keyObject(shortKey)))));
    }

    private static String metadata(String issuer, String keys) {
        return "{\"issuer\":\"" + issuer + "\",\"jwks_uri\":\"" + keys + "\"}";
    }

    private static String keySet(String member) {
        return "{\"keys\":[" + member + "]}";
    }

    private static String keyObject(RSAPublicKey key) {
        return "{\"kty\":\"RSA\",\"use\":\"sig\",\"kid\":\"preview-key\",\"alg\":\"RS256\",\"n\":\""
                + binary(key.getModulus()) + "\",\"e\":\"" + binary(key.getPublicExponent()) + "\"}";
    }

    private static String binary(BigInteger value) {
        var bytes = value.toByteArray();
        if (bytes[0] == 0) bytes = Arrays.copyOfRange(bytes, 1, bytes.length);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }
}
