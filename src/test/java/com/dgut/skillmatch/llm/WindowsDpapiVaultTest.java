package com.dgut.skillmatch.llm;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

@EnabledOnOs(OS.WINDOWS)
class WindowsDpapiVaultTest {
    @TempDir Path temp;

    @Test
    void roundTripPersistenceReplacementIsolationAndClear() throws Exception {
        Path file = temp.resolve("private").resolve("one.dpapi");
        var vault = new WindowsDpapiVault(file, "synthetic-scope");
        char[] initial = "synth-vault-key-1-never-real".toCharArray();
        assertNull(vault.load());
        try (var input = new AiCredentialVault.Entry(false, initial.clone())) {
            vault.store(input);
        }
        assertFalse(Files.readString(file, StandardCharsets.ISO_8859_1).contains(new String(initial)));
        var restarted = new WindowsDpapiVault(file, "synthetic-scope");
        try (var saved = restarted.load()) {
            assertFalse(saved.enabled());
            assertArrayEquals(initial, saved.key());
        }
        assertThrows(IOException.class, new WindowsDpapiVault(file, "other-workspace")::load);

        char[] next = "synth-vault-key-2-never-real".toCharArray();
        try (var input = new AiCredentialVault.Entry(true, next.clone())) {
            restarted.store(input);
        }
        try (var saved = vault.load()) {
            assertTrue(saved.enabled());
            assertArrayEquals(next, saved.key());
        }
        assertFalse(Files.readString(file, StandardCharsets.ISO_8859_1).contains(new String(next)));
        try (var files = Files.list(file.getParent())) {
            assertEquals(1, files.count());
        }
        Files.write(file, new byte[]{1, 2, 3});
        assertThrows(IOException.class, vault::load);
        restarted.clear();
        assertNull(vault.load());
    }
    @Test
    void sealedStateCanBeOpenedAfterWriterJvmExits() throws Exception {
        Path file = temp.resolve("restart.dpapi");
        child("write", file);
        char[] synthetic = "synthetic-across-jvm-not-a-real-key".toCharArray();
        assertFalse(Files.readString(file, StandardCharsets.ISO_8859_1).contains(new String(synthetic)));
        child("read", file);
        child("clear", file);
        assertFalse(Files.exists(file));
    }

    private void child(String operation, Path file) throws Exception {
        String cp = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        var process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java.exe").toString(),
                "-cp", cp, DpapiProbe.class.getName(), operation, file.toString())
                .redirectErrorStream(true).start();
        try {
            assertTrue(process.waitFor(20, TimeUnit.SECONDS), "DPAPI test worker timed out");
            String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            assertEquals(0, process.exitValue(), output);
        } finally {
            if (process.isAlive()) process.destroyForcibly();
        }
    }

    public static final class DpapiProbe {
        public static void main(String[] args) throws Exception {
            var store = new WindowsDpapiVault(Path.of(args[1]), "synthetic-restart");
            try (var expected = new AiCredentialVault.Entry(true,
                    "synthetic-across-jvm-not-a-real-key".toCharArray())) {
                switch (args[0]) {
                    case "write" -> store.store(expected);
                    case "read" -> {
                        try (var value = store.load()) {
                            if (value == null || !value.enabled()
                                    || !java.util.Arrays.equals(expected.key(), value.key())) {
                                throw new IllegalStateException("Persisted DPAPI value invalid");
                            }
                        }
                    }
                    case "clear" -> store.clear();
                    default -> throw new IllegalArgumentException("Unknown test operation");
                }
            }
        }
    }
}
