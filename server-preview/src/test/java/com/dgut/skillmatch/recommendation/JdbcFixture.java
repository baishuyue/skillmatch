package com.dgut.skillmatch.recommendation;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Properties;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Explicit integration tests only. The independent verifier owns the disposable
 * instance, TLS root, principals, schema and filtered observation view.
 */
final class JdbcFixture implements AutoCloseable {
    record Event(long thread, long event) {}

    private final Properties config = new Properties();
    private final int port;
    private final Connection observer;

    JdbcFixture() throws IOException, SQLException {
        var file = Path.of(System.getenv().getOrDefault("M1D_FIXTURE", ""));
        assertTrue(file.isAbsolute() && Files.isRegularFile(file, NOFOLLOW_LINKS)
                && Files.getPosixFilePermissions(file, NOFOLLOW_LINKS)
                .equals(PosixFilePermissions.fromString("rw-------")), "isolated test fixture required");
        try (var input = Files.newInputStream(file, NOFOLLOW_LINKS)) {
            config.load(input);
        }
        port = Integer.parseInt(value("port"));
        assertTrue(port >= 1024 && port <= 65535);
        assertTrue(value("uuid").matches("[a-f0-9-]{36}"));
        assertTrue(Path.of(value("trust")).isAbsolute() && Files.isRegularFile(Path.of(value("trust")), NOFOLLOW_LINKS));
        observer = open("observer");
    }

    private String value(String name) {
        var value = config.getProperty(name);
        assertTrue(value != null && !value.isBlank(), "missing fixture field");
        return value;
    }

    private Connection open(String role) throws SQLException {
        String schema = role.equals("observer") ? "m1d_watch" : "m1d_case";
        var settings = new Properties();
        settings.setProperty("user", "m1d_" + role);
        settings.setProperty("password", value(role));
        settings.setProperty("sslMode", "VERIFY_IDENTITY");
        settings.setProperty("tlsVersions", "TLSv1.3");
        settings.setProperty("trustCertificateKeyStoreUrl", Path.of(value("trust")).toUri().toASCIIString());
        settings.setProperty("trustCertificateKeyStoreType", "PKCS12");
        settings.setProperty("trustCertificateKeyStorePassword", value("trustPass"));
        settings.setProperty("fallbackToSystemTrustStore", "false");
        settings.setProperty("fallbackToSystemKeyStore", "false");
        settings.setProperty("autoReconnect", "false");
        settings.setProperty("readOnlyPropagatesToServer", "true");
        settings.setProperty("useServerPrepStmts", "false");
        settings.setProperty("connectionTimeZone", "UTC");
        settings.setProperty("connectTimeout", "3000");
        settings.setProperty("socketTimeout", "5000");
        var c = DriverManager.getConnection("jdbc:mysql://127.0.0.1:" + port + "/" + schema, settings);
        boolean verified = false;
        try {
            try (var s = c.createStatement();
                 var r = s.executeQuery("SELECT @@server_uuid,@@port,DATABASE(),CURRENT_USER()")) {
                assertTrue(c.getAutoCommit() && r.next() && value("uuid").equals(r.getString(1))
                        && port == r.getInt(2) && schema.equals(r.getString(3))
                        && ("m1d_" + role + "@127.0.0.1").equals(r.getString(4)) && !r.next(),
                        "fixture attribution failed");
            }
            verified = true;
            return c;
        } finally {
            if (!verified) c.close();
        }
    }

    Connection reader() throws SQLException {
        return open("reader");
    }

    @FunctionalInterface
    interface Write {
        void run(Connection writer) throws SQLException;
    }

    /** A synchronous commit on a physically separate connection forms the test barrier. */
    void commit(Write write) {
        try (var writer = open("writer")) {
            writer.setAutoCommit(false);
            boolean done = false;
            try {
                write.run(writer);
                writer.commit();
                done = true;
            } finally {
                if (!done) writer.rollback();
            }
        } catch (SQLException failed) {
            throw unavailable(failed);
        }
    }

    static void change(Connection writer, int expected, String sql, Object... args) throws SQLException {
        try (var s = writer.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) {
                Object value = args[i];
                s.setObject(i + 1, value instanceof Instant utc ? LocalDateTime.ofInstant(utc, ZoneOffset.UTC) : value);
            }
            assertEquals(expected, s.executeUpdate(), "fixture change count");
        }
    }

    /** Positive transaction evidence is mandatory. No view row is meaningful only after a known-open session. */
    Event observe(long id, String state) {
        try (var q = observer.prepareStatement("""
                SELECT THREAD_ID,EVENT_ID,STATE,ACCESS_MODE,ISOLATION_LEVEL,AUTOCOMMIT
                FROM m1d_watch.reader_transactions WHERE PROCESSLIST_ID=?
                """)) {
            q.setLong(1, id);
            try (var r = q.executeQuery()) {
                if (!r.next()) return null;
                var event = new Event(r.getLong(1), r.getLong(2));
                assertTrue(event.thread() > 0);
                if (state != null) {
                    assertTrue(event.event() > 0);
                    assertEquals(state, r.getString(3));
                    assertEquals("READ ONLY", r.getString(4));
                    assertEquals("REPEATABLE READ", r.getString(5));
                    assertEquals("NO", r.getString(6));
                }
                assertFalse(r.next());
                return event;
            }
        } catch (SQLException unavailable) {
            throw unavailable(unavailable);
        }
    }

    void gone(long id) {
        long start = System.nanoTime();
        while (observe(id, null) != null) {
            assertTrue(System.nanoTime() - start < Duration.ofSeconds(3).toNanos(), "reader session still present");
        }
    }

    static AssertionError unavailable(SQLException error) {
        return new AssertionError("fixture SQL unavailable (" + error.getErrorCode() + ")");
    }

    @Override public void close() throws SQLException {
        config.clear();
        observer.close();
    }
}
