package com.dgut.skillmatch.llm;

import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.Structure;
import com.sun.jna.WString;
import com.sun.jna.win32.StdCallLibrary;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HexFormat;

/** DPAPI 当前 Windows 登录用户，不设置 CRYPTPROTECT_LOCAL_MACHINE。非 Windows 关闭。 */
public final class WindowsDpapiVault implements AiCredentialVault {
    private static final int UI_FORBIDDEN = 1;
    private static final int MAX_FILE = 8192;
    private final Path file;
    private final byte[] scope;

    WindowsDpapiVault(Path file, String scopeId) {
        this.file = file;
        this.scope = scopeId.getBytes(StandardCharsets.UTF_8);
    }

    static WindowsDpapiVault forDatabase(String jdbcUrl) {
        String root = System.getenv("LOCALAPPDATA");
        String identity = jdbcUrl.split("\\?", 2)[0];
        String partition;
        try {
            partition = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(identity.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable");
        }
        Path dir = root == null || root.isBlank() ? null : Path.of(root);
        return new WindowsDpapiVault(dir == null || !dir.isAbsolute() ? null :
                dir.resolve("SkillMatch").resolve("Private").resolve(partition + ".dpapi"),
                "SkillMatch/DeepSeek/v1/" + partition);
    }

    @Override
    public boolean supported() {
        return file != null && System.getProperty("os.name").startsWith("Windows");
    }

    @Override
    public Entry load() throws IOException {
        requireSupported();
        byte[] sealed;
        try (var input = Files.newInputStream(file)) {
            sealed = input.readNBytes(MAX_FILE + 1);
        } catch (NoSuchFileException e) {
            return null;
        }
        if (sealed.length > MAX_FILE || sealed.length == 0) throw vaultFailure();
        byte[] payload = protect(sealed, false);
        try {
            if (payload.length < 3 || payload.length > 514 || payload[0] != 1
                    || (payload[1] != 0 && payload[1] != 1)) throw vaultFailure();
            for (int i = 2; i < payload.length; i++) {
                if (payload[i] < 33 || payload[i] > 126) throw vaultFailure();
            }
            char[] key = new char[payload.length - 2];
            for (int i = 0; i < key.length; i++) key[i] = (char) payload[i + 2];
            return new Entry(payload[1] == 1, key);
        } finally {
            Arrays.fill(payload, (byte) 0);
        }
    }

    @Override
    public void store(Entry entry) throws IOException {
        requireSupported();
        byte[] payload = new byte[2 + entry.key().length];
        byte[] sealed;
        try {
            payload[0] = 1;
            payload[1] = (byte) (entry.enabled() ? 1 : 0);
            for (int i = 0; i < entry.key().length; i++) payload[i + 2] = (byte) entry.key()[i];
            sealed = protect(payload, true);
        } finally {
            Arrays.fill(payload, (byte) 0);
        }
        Files.createDirectories(file.getParent());
        Path temporary = Files.createTempFile(file.getParent(), "skillmatch-", ".protected");
        try {
            Files.write(temporary, sealed);
            Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    @Override
    public void clear() throws IOException {
        requireSupported();
        Files.deleteIfExists(file);
    }

    private void requireSupported() throws IOException {
        if (!supported()) throw vaultFailure();
    }

    private byte[] protect(byte[] payload, boolean encrypt) throws IOException {
        try (Scratch data = new Scratch(payload.length); Scratch scopeMemory = new Scratch(scope.length)) {
            try {
                data.write(0, payload, 0, payload.length);
                scopeMemory.write(0, scope, 0, scope.length);
                NativeBlob source = new NativeBlob(data, payload.length);
                NativeBlob entropy = new NativeBlob(scopeMemory, scope.length);
                NativeBlob target = new NativeBlob();
                try {
                    int ok = encrypt
                            ? Crypt32.API.CryptProtectData(source, null, entropy, null, null, UI_FORBIDDEN, target)
                            : Crypt32.API.CryptUnprotectData(source, null, entropy, null, null, UI_FORBIDDEN, target);
                    if (ok == 0 || target.bytes == null || target.length <= 0 || target.length > MAX_FILE)
                        throw vaultFailure();
                    return target.bytes.getByteArray(0, target.length);
                } finally {
                    if (target.bytes != null) {
                        if (target.length > 0) target.bytes.clear(target.length);
                        Kernel32.API.LocalFree(target.bytes);
                    }
                }
            } finally {
                data.clear();
            }
        } catch (LinkageError | RuntimeException e) {
            throw vaultFailure();
        }
    }

    private static IOException vaultFailure() {
        return new IOException("Windows 密钥保管不可用，未尝试联网");
    }

    private static final class Scratch extends Memory implements AutoCloseable {
        Scratch(long size) { super(size); }
        @Override public void close() { dispose(); }
    }

    @Structure.FieldOrder({"length", "bytes"})
    public static class NativeBlob extends Structure {
        public int length;
        public Pointer bytes;
        public NativeBlob() {}
        NativeBlob(Pointer memory, int size) { length = size; bytes = memory; }
    }

    public interface Crypt32 extends StdCallLibrary {
        Crypt32 API = Native.load("Crypt32", Crypt32.class);
        int CryptProtectData(NativeBlob in, WString description, NativeBlob entropy, Pointer reserved,
                             Pointer prompt, int flags, NativeBlob out);
        int CryptUnprotectData(NativeBlob in, Pointer description, NativeBlob entropy, Pointer reserved,
                               Pointer prompt, int flags, NativeBlob out);
    }

    public interface Kernel32 extends StdCallLibrary {
        Kernel32 API = Native.load("Kernel32", Kernel32.class);
        Pointer LocalFree(Pointer memory);
    }
}
